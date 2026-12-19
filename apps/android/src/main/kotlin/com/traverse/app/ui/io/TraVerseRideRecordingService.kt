package com.traverse.app.ui.io

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.traverse.adapters.location.AndroidFgsStartEligibility
import com.traverse.adapters.location.AndroidLocationFgsContract
import com.traverse.adapters.location.AndroidLocationPermissionSnapshot
import com.traverse.app.MainActivity
import com.traverse.app.TraVerseApplication
import com.traverse.domain.model.GeoCoordinate
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TraVerseRideRecordingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val locationController by lazy { AndroidLocationFeedController(applicationContext) }
    private var phaseObserverJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRecordingAndSelf()
            return START_NOT_STICKY
        }

        val appGraph = (application as? TraVerseApplication)?.appGraph
        val snapshot = locationController.readPermissionSnapshot(isAppInForeground = true)
        val hasFgsLocationPermission = locationController.hasForegroundLocationServicePermission()
        if (!canStartForegroundLocationService(snapshot, Build.VERSION.SDK_INT, hasFgsLocationPermission)) {
            handlePermissionLossOrBlockedStart(appGraph, snapshot)
            return START_NOT_STICKY
        }

        val notification = createPrivacySafeNotification()
        // INVARIANT: ADR-003 §2.3 — guard API 31+ ForegroundServiceStartNotAllowedException (IllegalStateException) and API 34+ SecurityException.
        val promotedToForeground = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!promotedToForeground) {
            handlePermissionLossOrBlockedStart(appGraph, snapshot)
            return START_NOT_STICKY
        }

        if (appGraph == null) {
            stopRecordingAndSelf()
            return START_NOT_STICKY
        }

        val currentPhase = appGraph.activeRideHudViewModel.uiState.value.phase
        if (currentPhase != RideRecordingPhase.RECORDING) {
            stopRecordingAndSelf()
            return START_NOT_STICKY
        }

        val listening = locationController.startListening(
            onFix = { point ->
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
        if (!listening) {
            handlePermissionLossOrBlockedStart(appGraph, snapshot)
            return START_NOT_STICKY
        }

        if (phaseObserverJob?.isActive != true) {
            phaseObserverJob = serviceScope.launch {
                appGraph.activeRideHudViewModel.uiState.collect { hudState ->
                    if (hudState.phase != RideRecordingPhase.RECORDING) {
                        stopRecordingAndSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        phaseObserverJob?.cancel()
        phaseObserverJob = null
        locationController.stopListening()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handlePermissionLossOrBlockedStart(
        appGraph: com.traverse.app.di.TraVerseAppGraph?,
        snapshot: AndroidLocationPermissionSnapshot,
    ) {
        if (appGraph != null) {
            val phase = appGraph.activeRideHudViewModel.uiState.value.phase
            if (phase == RideRecordingPhase.RECORDING) {
                appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
            }
            serviceScope.launch {
                appGraph.locationSessionAdapter.onAuthorizationChanged(
                    AndroidLocationFeedMapper.mapAuthorization(snapshot),
                )
            }
        }
        stopRecordingAndSelf()
    }

    private fun stopRecordingAndSelf() {
        phaseObserverJob?.cancel()
        phaseObserverJob = null
        locationController.stopListening()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun createPrivacySafeNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Запись заезда TraVerse",
                NotificationManager.IMPORTANCE_LOW,
            )
            channel.setShowBadge(false)
            manager.createNotificationChannel(channel)
        }
        val (title, text) = buildPrivacySafeNotificationContent()
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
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
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        const val ACTION_START: String = "com.traverse.app.action.START_RIDE_RECORDING"
        const val ACTION_STOP: String = "com.traverse.app.action.STOP_RIDE_RECORDING"
        const val CHANNEL_ID: String = "traverse_ride_recording"
        const val NOTIFICATION_ID: Int = 1001

        // INVARIANT: ADR-003 & ADR-006 — zero GPS coordinates, hex IDs, or PII in notification text.
        fun buildPrivacySafeNotificationContent(): Pair<String, String> =
            "TraVerse · Запись заезда" to "Офлайн-запись WAL 1 Гц активна"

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
            if (!canStartForegroundLocationService(snapshot, Build.VERSION.SDK_INT, hasFgsPermission)) {
                return false
            }
            val intent = Intent(context, TraVerseRideRecordingService::class.java).apply {
                action = ACTION_START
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
            if (phase == RideRecordingPhase.RECORDING) {
                if (!hasLocationPermission) {
                    stopService()
                    onMarkSystemInterruption()
                    return
                }
                if (!startService()) {
                    stopService()
                    onMarkSystemInterruption()
                }
            } else {
                stopService()
            }
        }

        fun stopRecordingService(context: Context) {
            val intent = Intent(context, TraVerseRideRecordingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
