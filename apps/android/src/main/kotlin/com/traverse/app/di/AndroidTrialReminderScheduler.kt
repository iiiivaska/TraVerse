package com.traverse.app.di

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort

// INVARIANT: ADR-004 §3 & Gate 9 — Day-11 trial notification MUST contain zero PII, zero GPS coordinates, zero H3, and zero HealthKit data.
data class ScheduledTrialReminder(
    val triggerAtEpochMs: Long,
    val title: String,
    val body: String,
    val managementUrl: String = PLAY_SUBSCRIPTIONS_URL,
) {
    companion object {
        const val PLAY_SUBSCRIPTIONS_URL: String = "https://play.google.com/store/account/subscriptions"
    }
}

interface TrialReminderPort {
    fun scheduleDay11Reminder(triggerAtEpochMs: Long, annualPriceDisplay: String? = null): Boolean
    fun cancelReminder()
}

interface TrialReminderAlarmGateway {
    fun schedule(reminder: ScheduledTrialReminder)
    fun cancel()
}

class AndroidAlarmManagerTrialReminderGateway(
    private val context: Context,
) : TrialReminderAlarmGateway {
    private val appContext = context.applicationContext

    override fun schedule(reminder: ScheduledTrialReminder) {
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(appContext, TrialReminderReceiver::class.java).apply {
            action = ACTION_TRIAL_DAY11_REMINDER
            putExtra(EXTRA_TITLE, reminder.title)
            putExtra(EXTRA_BODY, reminder.body)
            putExtra(EXTRA_MANAGEMENT_URL, reminder.managementUrl)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // WHY: Use inexact RTC_WAKEUP alarm so Android 12+ never requires SCHEDULE_EXACT_ALARM special permission.
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAtEpochMs, pendingIntent)
    }

    override fun cancel() {
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(appContext, TrialReminderReceiver::class.java).apply {
            action = ACTION_TRIAL_DAY11_REMINDER
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
        appContext.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    companion object {
        const val ACTION_TRIAL_DAY11_REMINDER: String = "com.traverse.app.action.TRIAL_DAY11_REMINDER"
        const val EXTRA_TITLE: String = "title"
        const val EXTRA_BODY: String = "body"
        const val EXTRA_MANAGEMENT_URL: String = "management_url"
        const val CHANNEL_ID: String = "traverse_trial_reminders"
        const val REQUEST_CODE: Int = 11_014
        const val NOTIFICATION_ID: Int = 11_014
    }
}

class TrialReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != AndroidAlarmManagerTrialReminderGateway.ACTION_TRIAL_DAY11_REMINDER) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val hasRuntimePermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notificationsEnabled = runCatching { manager.areNotificationsEnabled() }.getOrDefault(false)
        if (!canPostTrialNotification(Build.VERSION.SDK_INT, hasRuntimePermission, notificationsEnabled)) {
            return
        }

        val redactor = TraVerseRedactor()
        val title = redactor.redactMessage(
            intent.getStringExtra(AndroidAlarmManagerTrialReminderGateway.EXTRA_TITLE)
                ?: AndroidTrialReminderScheduler.DEFAULT_TITLE,
        )
        val body = redactor.redactMessage(
            intent.getStringExtra(AndroidAlarmManagerTrialReminderGateway.EXTRA_BODY)
                ?: AndroidTrialReminderScheduler.defaultBody(null),
        )
        val manageUri = Uri.parse(
            intent.getStringExtra(AndroidAlarmManagerTrialReminderGateway.EXTRA_MANAGEMENT_URL)
                ?: ScheduledTrialReminder.PLAY_SUBSCRIPTIONS_URL,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AndroidAlarmManagerTrialReminderGateway.CHANNEL_ID,
                "Напоминания о подписке",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            manager.createNotificationChannel(channel)
        }

        val manageIntent = Intent(Intent.ACTION_VIEW, manageUri).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            AndroidAlarmManagerTrialReminderGateway.REQUEST_CODE,
            manageIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, AndroidAlarmManagerTrialReminderGateway.CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        try {
            manager.notify(AndroidAlarmManagerTrialReminderGateway.NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // INVARIANT: gracefully skip notification if POST_NOTIFICATIONS is revoked concurrently on API 33+.
        }
    }

    companion object {
        internal fun canPostTrialNotification(
            sdkInt: Int,
            hasPostNotificationsPermission: Boolean,
            areNotificationsEnabled: Boolean,
        ): Boolean {
            if (!areNotificationsEnabled) return false
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission) return false
            return true
        }
    }
}

class AndroidTrialReminderScheduler(
    private val gateway: TrialReminderAlarmGateway,
    private val clock: Clock,
    private val redactor: RedactorPort = TraVerseRedactor(),
) : TrialReminderPort {
    @Volatile
    var lastScheduledReminder: ScheduledTrialReminder? = null
        private set

    override fun scheduleDay11Reminder(triggerAtEpochMs: Long, annualPriceDisplay: String?): Boolean {
        val now = clock.nowEpochMs()
        if (triggerAtEpochMs <= now) {
            cancelReminder()
            return false
        }
        val sanitizedPrice = annualPriceDisplay
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 32 }
            ?.let { redactor.redactMessage(it) }
        val reminder = ScheduledTrialReminder(
            triggerAtEpochMs = triggerAtEpochMs,
            title = redactor.redactMessage(DEFAULT_TITLE),
            body = redactor.redactMessage(defaultBody(sanitizedPrice)),
            managementUrl = ScheduledTrialReminder.PLAY_SUBSCRIPTIONS_URL,
        )
        gateway.schedule(reminder)
        lastScheduledReminder = reminder
        return true
    }

    override fun cancelReminder() {
        gateway.cancel()
        lastScheduledReminder = null
    }

    fun syncWithEntitlementState(
        accessState: AccessState,
        trialReminderAtEpochMs: Long?,
        annualPriceDisplay: String? = null,
    ) {
        // INVARIANT: ADR-004 §3 — preserve Day-11 reminder even when a trial rider goes offline (PRO_OFFLINE_GRACE); cancel on conversion/cancellation.
        val isActiveTrial = accessState == AccessState.PRO_TRIAL || accessState == AccessState.PRO_OFFLINE_GRACE
        if (isActiveTrial && trialReminderAtEpochMs != null) {
            scheduleDay11Reminder(trialReminderAtEpochMs, annualPriceDisplay)
        } else {
            cancelReminder()
        }
    }

    companion object {
        const val DEFAULT_TITLE: String = "3 дня до окончания пробного периода TraVerse Pro"

        fun defaultBody(annualPriceDisplay: String?): String =
            if (!annualPriceDisplay.isNullOrBlank()) {
                "Пробный период TraVerse Pro завершится через 3 дня ($annualPriceDisplay). Управляйте подпиской в Google Play."
            } else {
                "Пробный период TraVerse Pro завершится через 3 дня. Управляйте подпиской в Google Play."
            }
    }
}
