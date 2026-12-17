package com.watchtoolkit.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.watchtoolkit.app.MainActivity
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.registry.ToolRegistry

object NoiseGuardNotifier {
    const val CHANNEL_MONITORING = "noise_guard_monitoring"
    const val CHANNEL_ALERTS = "hearing_health_alerts_v2"
    private const val LEGACY_CHANNEL_ALERTS = "hearing_health_alerts"

    const val NOTIF_ID_FOREGROUND = 2001
    const val NOTIF_ID_LOUD_ALERT = 2002
    const val NOTIF_ID_DOSE_ALERT = 2003
    const val NOTIF_ID_REBOOT_REMINDER = 2004
    const val NOTIF_ID_WATCHDOG_STOPPED = 2005
    const val NOTIF_ID_TEST_ALERT = 2006

    private val STRONG_ALERT_VIBRATION = longArrayOf(0L, 280L, 120L, 420L, 120L, 520L)

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(LEGACY_CHANNEL_ALERTS) != null) {
            runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ALERTS) }
        }
        val monitorChannel = NotificationChannel(
            CHANNEL_MONITORING,
            "Sound Monitoring",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Active foreground indicator while Sound Meter or Noise Guard runs."
            setShowBadge(false)
        }
        val soundAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val alertsChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Hearing Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority vibration and sound alerts for loud environments and dose limits."
            enableVibration(true)
            vibrationPattern = STRONG_ALERT_VIBRATION
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), soundAttrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(monitorChannel)
        nm.createNotificationChannel(alertsChannel)
    }

    fun canPostNotifications(context: Context): Boolean {
        val permGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!permGranted) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.areNotificationsEnabled()
    }

    fun isAlertChannelBlocked(context: Context): Boolean {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return true
        val channel = nm.getNotificationChannel(CHANNEL_ALERTS) ?: return true
        return channel.importance == NotificationManager.IMPORTANCE_NONE
    }

    fun isBedtimeOrTheaterActive(context: Context): Boolean {
        val bedtime = runCatching {
            Settings.Global.getInt(context.contentResolver, "bedtime_mode", 0)
        }.getOrDefault(0)
        val theater = runCatching {
            Settings.Global.getInt(context.contentResolver, "theater_mode_on", 0)
        }.getOrDefault(0)
        return bedtime != 0 || theater != 0
    }

    fun buildForegroundNotification(
        context: Context,
        statusTitle: String,
        statusDetail: String,
        chipStatusText: String,
        showNoiseGuardActions: Boolean,
        isMonitoringPaused: Boolean = false,
        thresholdDb: Int = 85,
        mode: NoiseGuardMode = NoiseGuardMode.ECO
    ): Notification {
        ensureChannels(context)
        val openTargetRoute = if (showNoiseGuardActions) ToolId.HEARING.route else ToolId.SOUND.route
        val openIntent = PendingIntent.getActivity(
            context,
            10,
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_TOOL_ROUTE, openTargetRoute)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_MONITORING)
            .setSmallIcon(if (showNoiseGuardActions) R.drawable.ic_tile_noise_guard else R.drawable.ic_tile_sound)
            .setContentTitle(statusTitle)
            .setContentText(statusDetail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusDetail))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent)

        if (showNoiseGuardActions) {
            if (isMonitoringPaused) {
                builder.addAction(buildStartResumeAction(context))
            } else {
                builder.addAction(buildStopCompatAction(context))
            }
            builder.addAction(buildSnoozeCompatAction(context))
            builder.addAction(buildThresholdAction(context, deltaDb = -5, label = "Thresh -5 ($thresholdDb)"))
            builder.addAction(buildThresholdAction(context, deltaDb = +5, label = "Thresh +5 ($thresholdDb)"))
            builder.addAction(buildModeToggleAction(context, mode))
            builder.addAction(
                NotificationCompat.Action.Builder(0, "Open Report", openIntent).build()
            )
        }

        val ongoingStatus = Status.forPart(Status.TextPart(chipStatusText))
        val ongoing = OngoingActivity.Builder(context, NOTIF_ID_FOREGROUND, builder)
            .setStaticIcon(if (showNoiseGuardActions) R.drawable.ic_tile_noise_guard else R.drawable.ic_tile_sound)
            .setTouchIntent(openIntent)
            .setTitle(if (showNoiseGuardActions) "Noise Guard" else "Sound Meter")
            .setStatus(ongoingStatus)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        ongoing.apply(context)

        return builder.build()
    }

    @SuppressLint("MissingPermission")
    fun postLoudEnvironmentAlert(context: Context, message: String) {
        if (!canPostNotifications(context) || isBedtimeOrTheaterActive(context)) return
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openReport = PendingIntent.getActivity(
            context,
            11,
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_TOOL_ROUTE, ToolId.HEARING.route)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_tile_hearing)
            .setContentTitle("Hearing Health")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(STRONG_ALERT_VIBRATION)
            .setAutoCancel(true)
            .setContentIntent(openReport)
            .addAction(buildSnoozeCompatAction(context))
            .addAction(buildStopCompatAction(context))
            .build()
        nm.notify(NOTIF_ID_LOUD_ALERT, notif)
    }

    @SuppressLint("MissingPermission")
    fun postDoseLimitAlert(context: Context, percentReached: Int, currentDosePct: Double) {
        if (!canPostNotifications(context) || isBedtimeOrTheaterActive(context)) return
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openReport = PendingIntent.getActivity(
            context,
            12,
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_TOOL_ROUTE, ToolId.HEARING.route)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = if (percentReached >= 100) {
            "Estimated daily noise dose reached ${currentDosePct.toInt()}% (100% limit)."
        } else {
            "Estimated daily noise dose reached ${currentDosePct.toInt()}% (80% warning)."
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_tile_hearing)
            .setContentTitle("Daily Noise Dose")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(STRONG_ALERT_VIBRATION)
            .setAutoCancel(true)
            .setContentIntent(openReport)
            .addAction(buildSnoozeCompatAction(context))
            .addAction(buildStopCompatAction(context))
            .build()
        nm.notify(NOTIF_ID_DOSE_ALERT, notif)
    }

    @SuppressLint("MissingPermission")
    fun postRebootReminder(context: Context) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val resumeIntent = PendingIntent.getActivity(
            context,
            13,
            Intent(context, NoiseGuardTrampolineActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_tile_noise_guard)
            .setContentTitle("Noise Guard paused")
            .setContentText("Watch rebooted. Tap to resume Noise Guard.")
            .setAutoCancel(true)
            .setContentIntent(resumeIntent)
            .addAction(NotificationCompat.Action.Builder(0, "Resume", resumeIntent).build())
            .addAction(buildStopCompatAction(context))
            .build()
        nm.notify(NOTIF_ID_REBOOT_REMINDER, notif)
    }

    @SuppressLint("MissingPermission")
    fun postWatchdogStoppedAlert(context: Context) {
        if (!canPostNotifications(context) || isBedtimeOrTheaterActive(context)) return
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val resumeIntent = PendingIntent.getActivity(
            context,
            14,
            Intent(context, NoiseGuardTrampolineActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val diagIntent = PendingIntent.getActivity(
            context,
            15,
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_TOOL_ROUTE, ToolRegistry.ROUTE_DIAGNOSTICS)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_tile_noise_guard)
            .setContentTitle("Noise Guard stopped")
            .setContentText("Noise Guard stopped. Tap to resume")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Noise Guard stopped. Tap to resume"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVibrate(STRONG_ALERT_VIBRATION)
            .setAutoCancel(true)
            .setContentIntent(resumeIntent)
            .addAction(NotificationCompat.Action.Builder(0, "Resume", resumeIntent).build())
            .addAction(NotificationCompat.Action.Builder(0, "Diagnostics", diagIntent).build())
            .build()
        nm.notify(NOTIF_ID_WATCHDOG_STOPPED, notif)
    }

    @SuppressLint("MissingPermission")
    fun postTestAlert(context: Context, fromSelfTest: Boolean = false): Boolean {
        if (!canPostNotifications(context)) return false
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val openTarget = PendingIntent.getActivity(
            context,
            16,
            Intent(context, MainActivity::class.java).apply {
                putExtra(
                    MainActivity.EXTRA_TOOL_ROUTE,
                    if (fromSelfTest) ToolRegistry.ROUTE_SELF_TEST else ToolRegistry.ROUTE_HEARING_SETTINGS
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val msg = "Noise Guard alert check: high-priority notification and vibration active."
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_tile_hearing)
            .setContentTitle("Test Hearing Alert")
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(STRONG_ALERT_VIBRATION)
            .setAutoCancel(true)
            .setContentIntent(openTarget)
            .build()
        nm.notify(NOTIF_ID_TEST_ALERT, notif)
        return true
    }

    fun cancelAlertNotifications(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIF_ID_LOUD_ALERT)
        nm.cancel(NOTIF_ID_DOSE_ALERT)
        nm.cancel(NOTIF_ID_REBOOT_REMINDER)
        nm.cancel(NOTIF_ID_WATCHDOG_STOPPED)
    }

    private fun buildStartResumeAction(context: Context): NotificationCompat.Action {
        val pi = PendingIntent.getActivity(
            context,
            100,
            NoiseGuardInternalTrampolineActivity.createResumeIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Action.Builder(0, "Start / Resume", pi).build()
    }

    private fun buildSnoozeCompatAction(context: Context): NotificationCompat.Action {
        val pi = PendingIntent.getBroadcast(
            context,
            101,
            Intent(context, NoiseGuardActionReceiver::class.java).apply {
                action = NoiseGuardActionReceiver.ACTION_SNOOZE_1H
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Action.Builder(0, "Snooze 1h", pi).build()
    }

    private fun buildStopCompatAction(context: Context): NotificationCompat.Action {
        val pi = PendingIntent.getBroadcast(
            context,
            102,
            Intent(context, NoiseGuardActionReceiver::class.java).apply {
                action = NoiseGuardActionReceiver.ACTION_STOP_NOISE_GUARD
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Action.Builder(0, "Stop", pi).build()
    }

    private fun buildThresholdAction(
        context: Context,
        deltaDb: Int,
        label: String
    ): NotificationCompat.Action {
        val actionStr = if (deltaDb < 0) {
            NoiseGuardActionReceiver.ACTION_THRESHOLD_MINUS_5
        } else {
            NoiseGuardActionReceiver.ACTION_THRESHOLD_PLUS_5
        }
        val reqCode = if (deltaDb < 0) 103 else 104
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, NoiseGuardActionReceiver::class.java).apply {
                action = actionStr
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Action.Builder(0, label, pi).build()
    }

    private fun buildModeToggleAction(
        context: Context,
        currentMode: NoiseGuardMode
    ): NotificationCompat.Action {
        return if (currentMode == NoiseGuardMode.ECO) {
            // Switching Eco -> Continuous starts microphone: route through internal trampoline Activity.
            val pi = PendingIntent.getActivity(
                context,
                105,
                NoiseGuardInternalTrampolineActivity.createSwitchContinuousIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Action.Builder(0, "Mode: Eco -> Cont", pi).build()
        } else {
            val pi = PendingIntent.getBroadcast(
                context,
                106,
                Intent(context, NoiseGuardActionReceiver::class.java).apply {
                    action = NoiseGuardActionReceiver.ACTION_SET_MODE_ECO
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Action.Builder(0, "Mode: Cont -> Eco", pi).build()
        }
    }
}
