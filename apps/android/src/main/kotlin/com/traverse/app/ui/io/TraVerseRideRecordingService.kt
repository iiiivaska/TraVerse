package com.traverse.app.ui.io

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.traverse.adapters.location.AndroidFgsStartEligibility
import com.traverse.adapters.location.AndroidLocationFgsContract
import com.traverse.adapters.location.AndroidLocationPermissionSnapshot
import com.traverse.app.MainActivity
import com.traverse.app.TraVerseApplication
import com.traverse.app.di.AndroidGuidanceSummaryKey
import com.traverse.app.di.AndroidRideGuidanceSummary
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.ui.model.RideHudActiveTimer
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.domain.navigation.LiveManeuverSymbol
import com.traverse.domain.navigation.LiveRidePhaseBadge
import com.traverse.domain.navigation.LiveTelemetryUpdatePolicy
import com.traverse.domain.navigation.RideLiveTelemetryFormatter
import com.traverse.domain.navigation.RideLiveTelemetrySnapshot
import com.traverse.domain.navigation.RouteProgress
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

data class AndroidRideNotificationModel(
    val title: String,
    val collapsedText: String,
    val expandedText: String,
    val usesChronometer: Boolean,
    val showWhen: Boolean,
    val whenEpochMs: Long?,
    val primaryActionLabel: String,
    val primaryActionIntentAction: String,
    val openHudActionLabel: String,
    val visibility: Int,
    val category: String,
    val ongoing: Boolean,
    val onlyAlertOnce: Boolean,
    val snapshot: RideLiveTelemetrySnapshot,
) {
    // INVARIANT: ADR-006 §5.2 — never dump telemetry or notification content into crash breadcrumbs or logs.
    override fun toString(): String = "AndroidRideNotificationModel(<redacted>)"
}

enum class LockScreenActionOutcome {
    PAUSED_KEEP_FGS_ALIVE,
    RESUMED_GPS_LISTENING,
    STOP_SERVICE,
    PERMISSION_LOST_STOP_SERVICE,
    FOREGROUND_PROMOTION_DENIED_STOP_SERVICE,
    NO_OP,
}

class AndroidRideNotificationUpdateController(
    private val activeTimer: RideHudActiveTimer = RideHudActiveTimer(),
) {
    private var lastPushedSnapshot: RideLiveTelemetrySnapshot? = null
    private var lastPushedDistanceMeters: Double = 0.0
    private var lastPushedAtMonoMs: Long? = null
    private var lastGuidance: AndroidGuidanceSummaryKey? = null
    private var pausedGuidance: AndroidGuidanceSummaryKey? = null

    fun evaluateUpdate(
        hudState: ActiveRideHudUiState,
        routeProgress: RouteProgress?,
        bikeProfile: BikeValhallaProfile,
        nowEpochMs: Long,
        nowMonoMs: Long,
        force: Boolean = false,
    ): AndroidRideNotificationModel? {
        return evaluate(
            hudState, routeProgress, hudState.lockScreenSafeManeuverText, bikeProfile, nowEpochMs, nowMonoMs, force,
        )
    }

    internal fun evaluateVerifiedUpdates(
        hudState: ActiveRideHudUiState,
        guidance: AndroidRideGuidanceSummary?,
        bikeProfile: BikeValhallaProfile,
        nowEpochMs: Long,
        nowMonoMs: Long,
        force: Boolean = false,
        suspendGuidance: Boolean = false,
    ): List<AndroidRideNotificationModel> {
        val mayGuide = hudState.phase == RideRecordingPhase.RECORDING && !hudState.isAutoPaused && !suspendGuidance
        val previous = lastGuidance
        if (!mayGuide && previous != null) pausedGuidance = previous
        val verified = guidance?.takeIf {
            mayGuide && it.key.rideId == hudState.activeRideId && it.key != pausedGuidance &&
                it.guidance.status == GuidanceStatus.GUIDING
        }
        val next = verified?.key
        val changed = previous != next
        lastGuidance = next
        val clear = if (previous != null && next != null && changed) {
            evaluate(hudState, null, null, bikeProfile, nowEpochMs, nowMonoMs, force = true)
        } else {
            null
        }
        val title = verified?.let { it.guidance.maneuverLabel ?: "Ведение по маршруту" }
        val updated = evaluate(hudState, null, title, bikeProfile, nowEpochMs, nowMonoMs, force || changed)
        return listOfNotNull(clear, updated)
    }

    private fun evaluate(
        hudState: ActiveRideHudUiState,
        routeProgress: RouteProgress?,
        maneuverLabel: String?,
        bikeProfile: BikeValhallaProfile,
        nowEpochMs: Long,
        nowMonoMs: Long,
        force: Boolean,
    ): AndroidRideNotificationModel? {
        val badge = when (hudState.phase) {
            RideRecordingPhase.RECORDING -> LiveRidePhaseBadge.RECORDING
            RideRecordingPhase.PAUSED -> LiveRidePhaseBadge.PAUSED
            RideRecordingPhase.FINALIZING -> LiveRidePhaseBadge.FINALIZING
            RideRecordingPhase.IDLE,
            RideRecordingPhase.SUMMARY,
            -> return null
        }

        val timerElapsedMs = activeTimer.onStateChanged(
            phase = hudState.phase,
            startedAtMs = hudState.startedAtMs,
            nowMonoMs = nowMonoMs,
        )
        val effectiveElapsedMs = maxOf(hudState.elapsedActiveMs, timerElapsedMs)

        val snapshot = RideLiveTelemetryFormatter.format(
            phase = badge,
            elapsedActiveMs = effectiveElapsedMs,
            nowEpochMs = nowEpochMs,
            distanceMeters = hudState.distanceMeters,
            speedMps = if (badge == LiveRidePhaseBadge.RECORDING && !hudState.isAutoPaused) hudState.currentSpeedMps else 0.0,
            newHexCount = hudState.newHexCount,
            nextManeuver = routeProgress?.nextManeuver,
            distanceToNextManeuverMeters = routeProgress?.distanceToNextManeuverMeters,
            bikeProfile = bikeProfile,
        )

        val elapsedSinceLastPushMs = lastPushedAtMonoMs
            ?.let { (nowMonoMs - it).coerceAtLeast(0L) }
            ?: Long.MAX_VALUE

        val safeManeuverChanged = maneuverLabel != lastPushedLockScreenManeuverText ||
            hudState.isAutoPaused != lastPushedAutoPaused
        val shouldPush = force || safeManeuverChanged || LiveTelemetryUpdatePolicy.shouldPushUpdate(
            previous = lastPushedSnapshot,
            next = snapshot,
            previousDistanceMeters = lastPushedDistanceMeters,
            nextDistanceMeters = hudState.distanceMeters,
            elapsedSinceLastPushMs = elapsedSinceLastPushMs,
        )
        if (!shouldPush) return null

        lastPushedSnapshot = snapshot
        lastPushedDistanceMeters = hudState.distanceMeters
        lastPushedAtMonoMs = nowMonoMs
        lastPushedLockScreenManeuverText = maneuverLabel
        lastPushedAutoPaused = hudState.isAutoPaused
        return TraVerseRideRecordingService.buildNotificationModel(
            snapshot = snapshot,
            lockScreenSafeManeuverText = maneuverLabel,
            isAutoPaused = hudState.isAutoPaused,
        )
    }

    private var lastPushedLockScreenManeuverText: String? = null
    private var lastPushedAutoPaused: Boolean = false

    fun reset(resetActiveTimer: Boolean = true) {
        lastPushedSnapshot = null
        lastPushedDistanceMeters = 0.0
        lastPushedAtMonoMs = null
        lastGuidance = null
        pausedGuidance = null
        lastPushedLockScreenManeuverText = null
        lastPushedAutoPaused = false
        if (resetActiveTimer) {
            activeTimer.onStateChanged(RideRecordingPhase.IDLE, startedAtMs = null, nowMonoMs = 0L)
        }
    }
}

class TraVerseRideRecordingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val locationController by lazy { AndroidLocationFeedController(applicationContext) }
    private val notificationController = AndroidRideNotificationUpdateController(activeTimer = sharedRideHudActiveTimer)
    private var telemetryObserverJob: Job? = null
    private var routingLeaseJob: Job? = null
    private var isForegroundPromoted: Boolean = false
    private var isGpsListening: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val appGraph = (application as? TraVerseApplication)?.appGraph
        val hudState = appGraph?.activeRideHudViewModel?.uiState?.value
        if (action == ACTION_STOP || hudState?.isSavePending == true) {
            stopRecordingAndSelf(
                preservePausedTimer = hudState?.phase == RideRecordingPhase.PAUSED,
                startedAtMs = hudState?.startedAtMs,
            )
            return START_NOT_STICKY
        }

        if (action == ACTION_PAUSE || action == ACTION_RESUME) {
            if (appGraph == null) {
                stopRecordingAndSelf()
                return START_NOT_STICKY
            }
            val currentPhase = appGraph.activeRideHudViewModel.uiState.value.phase
            val outcome = handleLockScreenAction(
                action = action,
                phase = currentPhase,
                hasLocationPermission = locationController.hasAnyLocationPermission(),
                hasFgsLocationPermission = locationController.hasForegroundLocationServicePermission(),
                isForegroundPromoted = isForegroundPromoted,
                ensureForegroundPromoted = { ensureForegroundPromoted(appGraph, isAppInForeground = false) },
                stopListening = { stopGpsListening() },
                startListening = { ensureGpsListening(appGraph) },
                dispatchPause = { appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.PauseRide) },
                dispatchResume = { appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide) },
                onPermissionLost = {
                    handlePermissionLossOrBlockedStart(
                        appGraph = appGraph,
                        snapshot = locationController.readPermissionSnapshot(isAppInForeground = false),
                    )
                },
                stopSelf = {
                    val hudState = appGraph.activeRideHudViewModel.uiState.value
                    stopRecordingAndSelf(
                        preservePausedTimer = hudState.phase == RideRecordingPhase.PAUSED,
                        startedAtMs = hudState.startedAtMs,
                    )
                },
                onNotificationImmediatePush = {
                    pushNotificationForCurrentState(appGraph, force = false, suspendGuidance = action == ACTION_PAUSE)
                },
            )
            if (outcome == LockScreenActionOutcome.PAUSED_KEEP_FGS_ALIVE ||
                outcome == LockScreenActionOutcome.RESUMED_GPS_LISTENING
            ) {
                ensureTelemetryObserver(appGraph)
            }
            return START_NOT_STICKY
        }

        val snapshot = locationController.readPermissionSnapshot(isAppInForeground = true)
        val hasFgsLocationPermission = locationController.hasForegroundLocationServicePermission()
        if (!isForegroundPromoted) {
            if (!ensureForegroundPromoted(appGraph, isAppInForeground = true)) {
                handlePermissionLossOrBlockedStart(appGraph, snapshot)
                return START_NOT_STICKY
            }
        } else if (!locationController.hasAnyLocationPermission() || !hasFgsLocationPermission) {
            handlePermissionLossOrBlockedStart(appGraph, snapshot)
            return START_NOT_STICKY
        }

        if (appGraph == null) {
            stopRecordingAndSelf()
            return START_NOT_STICKY
        }

        when (appGraph.activeRideHudViewModel.uiState.value.phase) {
            RideRecordingPhase.RECORDING -> {
                if (!ensureGpsListening(appGraph)) {
                    handlePermissionLossOrBlockedStart(appGraph, snapshot)
                    return START_NOT_STICKY
                }
                pushNotificationForCurrentState(appGraph, force = false)
                ensureTelemetryObserver(appGraph)
            }

            RideRecordingPhase.PAUSED -> {
                stopGpsListening()
                pushNotificationForCurrentState(appGraph, force = false)
                ensureTelemetryObserver(appGraph)
            }

            RideRecordingPhase.IDLE,
            RideRecordingPhase.FINALIZING,
            RideRecordingPhase.SUMMARY,
            -> {
                stopRecordingAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        telemetryObserverJob?.cancel()
        telemetryObserverJob = null
        releaseScreenOffRoutingLease()
        val hudState = (application as? TraVerseApplication)?.appGraph?.activeRideHudViewModel?.uiState?.value
        if (hudState?.phase == RideRecordingPhase.PAUSED) {
            sharedRideHudActiveTimer.onStateChanged(
                phase = RideRecordingPhase.PAUSED,
                startedAtMs = hudState.startedAtMs,
                nowMonoMs = SystemClock.elapsedRealtime(),
            )
            notificationController.reset(resetActiveTimer = false)
        } else {
            notificationController.reset(resetActiveTimer = true)
        }
        stopGpsListening()
        isForegroundPromoted = false
        isForegroundRunning = false
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureForegroundPromoted(
        appGraph: TraVerseAppGraph?,
        isAppInForeground: Boolean,
    ): Boolean {
        if (isForegroundPromoted) return true
        val snapshot = locationController.readPermissionSnapshot(isAppInForeground = isAppInForeground)
        val hasFgsLocationPermission = locationController.hasForegroundLocationServicePermission()
        if (!canStartForegroundLocationService(snapshot, Build.VERSION.SDK_INT, hasFgsLocationPermission)) {
            return false
        }
        val initialNotification = buildInitialNotification(appGraph)
        // INVARIANT: ADR-003 §2.3 — guard API 31+ ForegroundServiceStartNotAllowedException (IllegalStateException) and API 34+ SecurityException.
        val promoted = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, initialNotification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (promoted) {
            isForegroundPromoted = true
            isForegroundRunning = true
        }
        return promoted
    }

    private fun ensureTelemetryObserver(appGraph: TraVerseAppGraph) {
        if (telemetryObserverJob?.isActive == true) return
        val bikeProfileFlow = appGraph.bikeGarageViewModel.uiState
            .map { garageState ->
                val activeBike = garageState.bikes.firstOrNull { it.bike.id == garageState.activeBikeId }
                    ?: garageState.bikes.firstOrNull()
                BikeValhallaProfile.fromBikeBrand(activeBike?.bike?.brand)
            }
            .distinctUntilChanged()

        telemetryObserverJob = serviceScope.launch {
            combine(
                appGraph.activeRideHudViewModel.uiState,
                appGraph.phoneGuidance?.systemSummary ?: flowOf(null),
                bikeProfileFlow,
            ) { hudState, _, bikeProfile ->
                hudState to bikeProfile
            }.collect { (hudState, bikeProfile) ->
                when (hudState.phase) {
                    RideRecordingPhase.RECORDING -> {
                        syncScreenOffRoutingLease(appGraph, hudState)
                        if (!locationController.hasAnyLocationPermission() ||
                            !locationController.hasForegroundLocationServicePermission()
                        ) {
                            handlePermissionLossOrBlockedStart(
                                appGraph = appGraph,
                                snapshot = locationController.readPermissionSnapshot(isAppInForeground = false),
                            )
                            return@collect
                        }
                        // INVARIANT: Keep GPS listener ACTIVE during AUTO_PAUSED (phase == RECORDING, isAutoPaused == true) so automatic resume at >= 1.8 m/s works with screen off.
                        if (shouldKeepGpsListening(hudState) && !isGpsListening && !ensureGpsListening(appGraph)) {
                            handlePermissionLossOrBlockedStart(
                                appGraph = appGraph,
                                snapshot = locationController.readPermissionSnapshot(isAppInForeground = false),
                            )
                            return@collect
                        }
                        maybeNotify(appGraph, bikeProfile, force = false)
                    }

                    RideRecordingPhase.PAUSED -> {
                        releaseScreenOffRoutingLease()
                        if (hudState.isSavePending) {
                            stopRecordingAndSelf(preservePausedTimer = true, startedAtMs = hudState.startedAtMs)
                            return@collect
                        }
                        // INVARIANT: Stop GPS fixes immediately while manually PAUSED, but keep FGS alive so lock-screen Resume avoids API 34+ ForegroundServiceStartNotAllowedException.
                        if (!shouldKeepGpsListening(hudState)) {
                            stopGpsListening()
                        }
                        if (!locationController.hasAnyLocationPermission() ||
                            !locationController.hasForegroundLocationServicePermission()
                        ) {
                            stopRecordingAndSelf(
                                preservePausedTimer = true,
                                startedAtMs = hudState.startedAtMs,
                            )
                            return@collect
                        }
                        maybeNotify(appGraph, bikeProfile, force = false)
                    }

                    RideRecordingPhase.IDLE,
                    RideRecordingPhase.FINALIZING,
                    RideRecordingPhase.SUMMARY,
                    -> {
                        releaseScreenOffRoutingLease()
                        stopRecordingAndSelf()
                    }
                }
            }
        }
    }

    private fun ensureGpsListening(appGraph: TraVerseAppGraph): Boolean {
        if (isGpsListening) return true
        val listening = locationController.startListening(
            onSignal = null,
            onTimedFix = { point, elapsedMs ->
                appGraph.activeRideHudViewModel.uiState.value.activeRideId?.let { rideId ->
                    appGraph.phoneGuidance?.acceptFix(rideId, point, elapsedMs)
                }
            },
            onFix = { point ->
                if (appGraph.activeRideHudViewModel.uiState.value.phase != RideRecordingPhase.RECORDING) {
                    return@startListening
                }
                val coord = GeoCoordinate(point.latDeg, point.lonDeg)
                appGraph.updateLastLiveCoordinate(coord)
                val discoveredHex = runCatching {
                    appGraph.h3.cell(coord, 10)
                }.getOrNull()
                appGraph.activeRideHudViewModel.onIntent(
                    ActiveRideHudIntent.RecordFix(point = point, discoveredHexId = discoveredHex),
                )
                // Drive RouteManeuverExtractor + RideVoiceCueEngine inside FGS so offline TTS works with screen off.
                appGraph.voiceGuidanceController.onLiveFix(
                    coordinate = coord,
                    newHexCount = appGraph.activeRideHudViewModel.uiState.value.newHexCount,
                    nowMs = appGraph.clock.nowEpochMs(),
                )
            },
            onPermissionRevoked = {
                val latest = locationController.readPermissionSnapshot(isAppInForeground = false)
                handlePermissionLossOrBlockedStart(appGraph, latest)
            },
        )
        isGpsListening = listening
        return listening
    }

    private fun syncScreenOffRoutingLease(
        appGraph: TraVerseAppGraph,
        hudState: ActiveRideHudUiState,
    ) {
        if (shouldHoldScreenOffRoutingLease(hudState)) {
            if (routingLeaseJob?.isActive == true) return
            // INVARIANT: Hold foregroundRouting lease inside FGS while RECORDING with an active route so locking the screen never closes Valhalla mid-ride.
            routingLeaseJob = serviceScope.launch {
                appGraph.foregroundRouting.whileInUse {
                    awaitCancellation()
                }
            }
        } else {
            releaseScreenOffRoutingLease()
        }
    }

    private fun releaseScreenOffRoutingLease() {
        routingLeaseJob?.cancel()
        routingLeaseJob = null
    }

    private fun stopGpsListening() {
        isGpsListening = false
        locationController.stopListening()
    }

    private fun pushNotificationForCurrentState(
        appGraph: TraVerseAppGraph,
        force: Boolean,
        suspendGuidance: Boolean = false,
    ) {
        maybeNotify(appGraph, resolveActiveBikeProfile(appGraph), force, suspendGuidance)
    }

    private fun maybeNotify(
        appGraph: TraVerseAppGraph,
        bikeProfile: BikeValhallaProfile,
        force: Boolean,
        suspendGuidance: Boolean = false,
    ) {
        if (!isForegroundPromoted) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val updates = notificationController.evaluateVerifiedUpdates(
            hudState = appGraph.activeRideHudViewModel.uiState.value,
            guidance = appGraph.phoneGuidance?.currentSystemSummary(),
            bikeProfile = bikeProfile,
            nowEpochMs = appGraph.clock.nowEpochMs(),
            nowMonoMs = SystemClock.elapsedRealtime(),
            force = force,
            suspendGuidance = suspendGuidance,
        )
        if (updates.isEmpty()) return
        ensureNotificationChannel(manager)
        for (model in updates) {
            runCatching { manager.notify(NOTIFICATION_ID, buildAndroidNotification(model)) }
        }
    }

    private fun buildInitialNotification(appGraph: TraVerseAppGraph?): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (manager != null) {
            ensureNotificationChannel(manager)
        }
        if (appGraph != null) {
            val model = notificationController.evaluateVerifiedUpdates(
                hudState = appGraph.activeRideHudViewModel.uiState.value,
                guidance = null,
                bikeProfile = resolveActiveBikeProfile(appGraph),
                nowEpochMs = appGraph.clock.nowEpochMs(),
                nowMonoMs = SystemClock.elapsedRealtime(),
                force = true,
            ).singleOrNull()
            if (model != null) {
                return buildAndroidNotification(model)
            }
        }
        return createFallbackPrivacySafeNotification()
    }

    private fun resolveActiveBikeProfile(appGraph: TraVerseAppGraph): BikeValhallaProfile {
        val garageState = appGraph.bikeGarageViewModel.uiState.value
        val activeBike = garageState.bikes.firstOrNull { it.bike.id == garageState.activeBikeId }
            ?: garageState.bikes.firstOrNull()
        return BikeValhallaProfile.fromBikeBrand(activeBike?.bike?.brand)
    }

    private fun handlePermissionLossOrBlockedStart(
        appGraph: TraVerseAppGraph?,
        snapshot: AndroidLocationPermissionSnapshot,
    ) {
        var preservePausedTimer = false
        var startedAtMs: Long? = null
        if (appGraph != null) {
            val state = appGraph.activeRideHudViewModel.uiState.value
            startedAtMs = state.startedAtMs
            if (state.phase == RideRecordingPhase.RECORDING) {
                appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
                preservePausedTimer = true
            } else if (state.phase == RideRecordingPhase.PAUSED) {
                preservePausedTimer = true
            }
            serviceScope.launch {
                appGraph.locationSessionAdapter.onAuthorizationChanged(
                    AndroidLocationFeedMapper.mapAuthorization(snapshot),
                )
            }
        }
        stopRecordingAndSelf(preservePausedTimer = preservePausedTimer, startedAtMs = startedAtMs)
    }

    private fun stopRecordingAndSelf(
        preservePausedTimer: Boolean = false,
        startedAtMs: Long? = null,
    ) {
        telemetryObserverJob?.cancel()
        telemetryObserverJob = null
        releaseScreenOffRoutingLease()
        if (preservePausedTimer) {
            sharedRideHudActiveTimer.onStateChanged(
                phase = RideRecordingPhase.PAUSED,
                startedAtMs = startedAtMs,
                nowMonoMs = SystemClock.elapsedRealtime(),
            )
            notificationController.reset(resetActiveTimer = false)
        } else {
            notificationController.reset(resetActiveTimer = true)
        }
        stopGpsListening()
        isForegroundPromoted = false
        isForegroundRunning = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun ensureNotificationChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Запись заезда TraVerse",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun createOpenHudPendingIntent(): PendingIntent {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_ACTIVE_HUD, true)
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_HUD,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildAndroidNotification(model: AndroidRideNotificationModel): Notification {
        val openHudPendingIntent = createOpenHudPendingIntent()
        val primaryIntent = Intent(this, TraVerseRideRecordingService::class.java).apply {
            action = model.primaryActionIntentAction
        }
        val primaryRequestCode = if (model.primaryActionIntentAction == ACTION_RESUME) {
            REQUEST_CODE_RESUME
        } else {
            REQUEST_CODE_PAUSE
        }
        val primaryPendingIntent = PendingIntent.getService(
            this,
            primaryRequestCode,
            primaryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val primaryIconRes = if (model.primaryActionIntentAction == ACTION_RESUME) {
            android.R.drawable.ic_media_play
        } else {
            android.R.drawable.ic_media_pause
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder
            .setContentTitle(model.title)
            .setContentText(model.collapsedText)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(model.ongoing)
            .setOnlyAlertOnce(model.onlyAlertOnce)
            .setVisibility(model.visibility)
            .setCategory(model.category)
            .setUsesChronometer(model.usesChronometer)
            .setShowWhen(model.showWhen)
            .setStyle(
                Notification.BigTextStyle()
                    .setBigContentTitle(model.title)
                    .bigText(model.expandedText),
            )
            .setContentIntent(openHudPendingIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource("android", primaryIconRes),
                    model.primaryActionLabel,
                    primaryPendingIntent,
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource("android", android.R.drawable.ic_menu_mylocation),
                    model.openHudActionLabel,
                    openHudPendingIntent,
                ).build(),
            )

        model.whenEpochMs?.let { builder.setWhen(it) }
        return builder.build()
    }

    private fun createFallbackPrivacySafeNotification(): Notification {
        val (title, text) = buildPrivacySafeNotificationContent()
        val pendingIntent = createOpenHudPendingIntent()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        const val ACTION_START: String = "com.traverse.app.action.START_RIDE_RECORDING"
        const val ACTION_STOP: String = "com.traverse.app.action.STOP_RIDE_RECORDING"
        const val ACTION_PAUSE: String = "com.traverse.app.action.PAUSE_RIDE_RECORDING"
        const val ACTION_RESUME: String = "com.traverse.app.action.RESUME_RIDE_RECORDING"
        const val EXTRA_OPEN_ACTIVE_HUD: String = "com.traverse.app.extra.OPEN_ACTIVE_HUD"
        const val CHANNEL_ID: String = "traverse_ride_recording"
        const val NOTIFICATION_ID: Int = 1001

        private const val REQUEST_CODE_OPEN_HUD: Int = 1001
        private const val REQUEST_CODE_PAUSE: Int = 1002
        private const val REQUEST_CODE_RESUME: Int = 1003

        @Volatile
        private var isForegroundRunning: Boolean = false

        // INVARIANT: Shared synchronized active-ride timer keeps Lock-Screen notification chronometer and Active Ride HUD elapsed time in sync across ON_STOP pauses and Activity recreation.
        internal val sharedRideHudActiveTimer: RideHudActiveTimer = RideHudActiveTimer()

        // INVARIANT: ADR-003 & ADR-006 — zero GPS coordinates, hex IDs, street names, or PII in notification text.
        fun buildPrivacySafeNotificationContent(): Pair<String, String> =
            "Запись заезда" to "Офлайн-запись на устройстве"

        fun shouldHoldScreenOffRoutingLease(hudState: ActiveRideHudUiState): Boolean =
            hudState.phase == RideRecordingPhase.RECORDING && hudState.activeRoute != null

        fun shouldKeepGpsListening(hudState: ActiveRideHudUiState): Boolean =
            hudState.phase == RideRecordingPhase.RECORDING || hudState.gpsListeningRequired

        fun buildNotificationModel(
            snapshot: RideLiveTelemetrySnapshot,
            lockScreenSafeManeuverText: String? = null,
            isAutoPaused: Boolean = false,
        ): AndroidRideNotificationModel {
            val isRecording = snapshot.phase == LiveRidePhaseBadge.RECORDING
            val isPaused = snapshot.phase == LiveRidePhaseBadge.PAUSED
            val title = formatRichNotificationTitle(
                snapshot = snapshot,
                lockScreenSafeManeuverText = lockScreenSafeManeuverText,
                isAutoPaused = isAutoPaused,
            )
            val collapsedText = formatRichNotificationMetricsLine(snapshot)
            val bikeLabel = formatHumanBikeProfileRu(snapshot.bikeProfileTagRu)
            val statusDetail = when {
                isRecording && isAutoPaused -> "Автопауза · GPS активен"
                snapshot.phase == LiveRidePhaseBadge.RECORDING -> "Офлайн-запись на устройстве"
                snapshot.phase == LiveRidePhaseBadge.PAUSED -> "Запись на паузе"
                else -> "Сохранение маршрута"
            }
            val expandedText = "$collapsedText\n$bikeLabel · $statusDetail"
            val runChronometer = isRecording && !isAutoPaused

            return AndroidRideNotificationModel(
                title = title,
                collapsedText = collapsedText,
                expandedText = expandedText,
                usesChronometer = runChronometer,
                showWhen = runChronometer,
                whenEpochMs = if (runChronometer) snapshot.chronometerBaseEpochMs else null,
                primaryActionLabel = if (isPaused) "Продолжить" else "Пауза",
                primaryActionIntentAction = if (isPaused) ACTION_RESUME else ACTION_PAUSE,
                openHudActionLabel = "Открыть HUD",
                visibility = Notification.VISIBILITY_PUBLIC,
                category = Notification.CATEGORY_NAVIGATION,
                ongoing = true,
                onlyAlertOnce = true,
                snapshot = snapshot,
            )
        }

        fun formatRichNotificationTitle(
            snapshot: RideLiveTelemetrySnapshot,
            lockScreenSafeManeuverText: String? = null,
            isAutoPaused: Boolean = false,
        ): String = when (snapshot.phase) {
            LiveRidePhaseBadge.PAUSED -> "Пауза · ${snapshot.elapsedStaticText}"
            LiveRidePhaseBadge.FINALIZING -> "Сохранение заезда · ${snapshot.elapsedStaticText}"
            LiveRidePhaseBadge.RECORDING -> {
                if (isAutoPaused) {
                    "Автопауза · ${snapshot.elapsedStaticText}"
                } else {
                    val safeOdin = lockScreenSafeManeuverText?.trim()?.takeIf { it.isNotEmpty() }
                    if (safeOdin != null) {
                        // INVARIANT: ADR-003/ADR-006 — lockScreenSafeManeuverText contains ONLY icon-safe direction + distance, NEVER street names.
                        safeOdin
                    } else if (snapshot.maneuverSymbol == LiveManeuverSymbol.FREE_RIDE) {
                        "Запись заезда"
                    } else {
                        val maneuverText = formatHumanManeuverRu(snapshot.maneuverSymbol)
                        val distText = formatHumanMetricUnit(snapshot.maneuverDistanceText)
                        if (distText.isNotEmpty()) "$distText · $maneuverText" else maneuverText
                    }
                }
            }
        }

        fun formatRichNotificationMetricsLine(snapshot: RideLiveTelemetrySnapshot): String {
            val distance = formatHumanMetricUnit(snapshot.distanceKmText)
            val speed = formatHumanMetricUnit(snapshot.speedKmhText)
            val hexWord = pluralizeHexesRu(snapshot.newHexCount)
            return "$distance · $speed · +${snapshot.newHexCount} $hexWord"
        }

        fun pluralizeHexesRu(count: Int): String {
            val absCount = kotlin.math.abs(count)
            val mod100 = absCount % 100
            val mod10 = absCount % 10
            return when {
                mod100 in 11..14 -> "гексов"
                mod10 == 1 -> "гекс"
                mod10 in 2..4 -> "гекса"
                else -> "гексов"
            }
        }

        private fun formatHumanManeuverRu(symbol: LiveManeuverSymbol): String = when (symbol) {
            LiveManeuverSymbol.FREE_RIDE -> "Запись заезда"
            LiveManeuverSymbol.STRAIGHT -> "Двигайтесь прямо"
            LiveManeuverSymbol.SLIGHT_LEFT -> "Держитесь левее"
            LiveManeuverSymbol.TURN_LEFT -> "Поверните налево"
            LiveManeuverSymbol.SHARP_LEFT -> "Резко налево"
            LiveManeuverSymbol.SLIGHT_RIGHT -> "Держитесь правее"
            LiveManeuverSymbol.TURN_RIGHT -> "Поверните направо"
            LiveManeuverSymbol.SHARP_RIGHT -> "Резко направо"
            LiveManeuverSymbol.U_TURN -> "Развернитесь"
            LiveManeuverSymbol.ARRIVE -> "Финиш маршрута"
        }

        private fun formatHumanMetricUnit(raw: String): String =
            raw.trim().lowercase(Locale.ROOT)

        private fun formatHumanBikeProfileRu(upperTagRu: String): String = when (upperTagRu.trim().uppercase(Locale.ROOT)) {
            "ШОССЕ" -> "Шоссе"
            "ЛЁГКИЙ ГРЕВЕЛ" -> "Лёгкий гревел"
            "MTB" -> "MTB"
            "ГОРОД" -> "Город"
            else -> upperTagRu.trim().lowercase(Locale.ROOT).replaceFirstChar { it.uppercase(Locale.ROOT) }
        }

        fun canStartForegroundLocationService(
            snapshot: AndroidLocationPermissionSnapshot,
            sdkInt: Int = Build.VERSION.SDK_INT,
            hasForegroundServiceLocationPermission: Boolean = true,
        ): Boolean {
            if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !hasForegroundServiceLocationPermission) {
                return false
            }
            return AndroidLocationFgsContract.checkFgsStartEligibility(snapshot) == AndroidFgsStartEligibility.ELIGIBLE
        }

        fun startRecordingService(context: Context, isAppInForeground: Boolean = true): Boolean {
            val controller = AndroidLocationFeedController(context)
            val snapshot = controller.readPermissionSnapshot(isAppInForeground)
            val hasFgsPermission = controller.hasForegroundLocationServicePermission()
            val intent = Intent(context, TraVerseRideRecordingService::class.java).apply {
                action = ACTION_START
            }
            if (isForegroundRunning) {
                if ((!snapshot.hasFineLocation && !snapshot.hasCoarseLocation) ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !hasFgsPermission)
                ) {
                    return false
                }
                val deliveredToRunningFgs = try {
                    context.startService(intent)
                    true
                } catch (_: SecurityException) {
                    false
                } catch (_: IllegalStateException) {
                    false
                } catch (_: Throwable) {
                    false
                }
                if (deliveredToRunningFgs) {
                    return true
                }
            }
            if (!canStartForegroundLocationService(snapshot, Build.VERSION.SDK_INT, hasFgsPermission)) {
                return false
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalStateException) {
                false
            } catch (_: Throwable) {
                false
            }
        }

        fun syncRecordingServiceForPhase(
            phase: RideRecordingPhase,
            hasLocationPermission: Boolean,
            startService: () -> Boolean,
            stopService: () -> Unit,
            onMarkSystemInterruption: () -> Unit,
        ) {
            when (phase) {
                RideRecordingPhase.RECORDING -> {
                    if (!hasLocationPermission) {
                        stopService()
                        onMarkSystemInterruption()
                        return
                    }
                    if (!startService()) {
                        stopService()
                        onMarkSystemInterruption()
                    }
                }

                RideRecordingPhase.PAUSED -> {
                    // INVARIANT: Android 14/15 (API 34+) blocks restarting location FGS from background/lock screen; keep FGS alive while PAUSED unless permission was revoked.
                    if (!hasLocationPermission) {
                        stopService()
                    }
                }

                RideRecordingPhase.IDLE,
                RideRecordingPhase.FINALIZING,
                RideRecordingPhase.SUMMARY,
                -> {
                    stopService()
                }
            }
        }

        fun handleLockScreenAction(
            action: String?,
            phase: RideRecordingPhase,
            hasLocationPermission: Boolean,
            hasFgsLocationPermission: Boolean = true,
            isForegroundPromoted: Boolean = true,
            ensureForegroundPromoted: () -> Boolean = { isForegroundPromoted },
            stopListening: () -> Unit,
            startListening: () -> Boolean,
            dispatchPause: () -> Unit,
            dispatchResume: () -> Unit,
            onPermissionLost: () -> Unit,
            stopSelf: () -> Unit,
            onNotificationImmediatePush: () -> Unit,
        ): LockScreenActionOutcome = when (action) {
            ACTION_STOP -> {
                stopSelf()
                LockScreenActionOutcome.STOP_SERVICE
            }

            ACTION_PAUSE -> when (phase) {
                RideRecordingPhase.RECORDING -> {
                    stopListening()
                    dispatchPause()
                    if (!isForegroundPromoted && !ensureForegroundPromoted()) {
                        stopSelf()
                        LockScreenActionOutcome.FOREGROUND_PROMOTION_DENIED_STOP_SERVICE
                    } else {
                        onNotificationImmediatePush()
                        LockScreenActionOutcome.PAUSED_KEEP_FGS_ALIVE
                    }
                }

                RideRecordingPhase.PAUSED -> {
                    stopListening()
                    if (!isForegroundPromoted && !ensureForegroundPromoted()) {
                        stopSelf()
                        LockScreenActionOutcome.FOREGROUND_PROMOTION_DENIED_STOP_SERVICE
                    } else {
                        onNotificationImmediatePush()
                        LockScreenActionOutcome.PAUSED_KEEP_FGS_ALIVE
                    }
                }

                RideRecordingPhase.IDLE,
                RideRecordingPhase.FINALIZING,
                RideRecordingPhase.SUMMARY,
                -> {
                    stopSelf()
                    LockScreenActionOutcome.STOP_SERVICE
                }
            }

            ACTION_RESUME -> when (phase) {
                RideRecordingPhase.PAUSED -> {
                    if (!hasLocationPermission || !hasFgsLocationPermission) {
                        stopListening()
                        onPermissionLost()
                        LockScreenActionOutcome.PERMISSION_LOST_STOP_SERVICE
                    } else if (!isForegroundPromoted && !ensureForegroundPromoted()) {
                        stopListening()
                        onPermissionLost()
                        LockScreenActionOutcome.FOREGROUND_PROMOTION_DENIED_STOP_SERVICE
                    } else if (!startListening()) {
                        onPermissionLost()
                        LockScreenActionOutcome.PERMISSION_LOST_STOP_SERVICE
                    } else {
                        dispatchResume()
                        onNotificationImmediatePush()
                        LockScreenActionOutcome.RESUMED_GPS_LISTENING
                    }
                }

                RideRecordingPhase.RECORDING -> {
                    if (!hasLocationPermission || !hasFgsLocationPermission) {
                        stopListening()
                        onPermissionLost()
                        LockScreenActionOutcome.PERMISSION_LOST_STOP_SERVICE
                    } else if (!isForegroundPromoted && !ensureForegroundPromoted()) {
                        stopListening()
                        onPermissionLost()
                        LockScreenActionOutcome.FOREGROUND_PROMOTION_DENIED_STOP_SERVICE
                    } else if (!startListening()) {
                        onPermissionLost()
                        LockScreenActionOutcome.PERMISSION_LOST_STOP_SERVICE
                    } else {
                        onNotificationImmediatePush()
                        LockScreenActionOutcome.RESUMED_GPS_LISTENING
                    }
                }

                RideRecordingPhase.IDLE,
                RideRecordingPhase.FINALIZING,
                RideRecordingPhase.SUMMARY,
                -> {
                    stopSelf()
                    LockScreenActionOutcome.STOP_SERVICE
                }
            }

            else -> LockScreenActionOutcome.NO_OP
        }

        fun shouldRouteToActiveHud(
            openActiveHudRequested: Boolean,
            isRideActive: Boolean,
            isAlreadyOnHud: Boolean,
        ): Boolean = openActiveHudRequested && isRideActive && !isAlreadyOnHud

        fun stopRecordingService(context: Context) {
            val intent = Intent(context, TraVerseRideRecordingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
