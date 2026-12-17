package com.watchtoolkit.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.WatchdogEvaluator
import kotlinx.coroutines.launch

/**
 * Passive 8-hour AlarmManager watchdog verifying Noise Guard burst health without touching the microphone.
 */
class NoiseGuardWatchdogReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_WATCHDOG_CHECK = "com.watchtoolkit.app.action.WATCHDOG_CHECK"
        private const val REQUEST_CODE = 4409

        fun schedule(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val triggerAt = SystemClock.elapsedRealtime() + WatchdogEvaluator.WATCHDOG_INTERVAL_MS
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                WatchdogEvaluator.WATCHDOG_INTERVAL_MS,
                pendingIntent(context)
            )
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.cancel(pendingIntent(context))
        }

        private fun pendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, NoiseGuardWatchdogReceiver::class.java).apply {
                action = ACTION_WATCHDOG_CHECK
            }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_WATCHDOG_CHECK) return
        val app = context.applicationContext as? WatchToolkitApp ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val settings = app.preferences.getHearingSettings()
                if (!settings.soundMonitoringEnabled) {
                    cancel(context)
                    return@launch
                }
                val pausedNow = app.hearingStore.pauseReason.value != null
                val eval = app.watchdogStore.runPassiveCheck(
                    monitoringEnabled = true,
                    pausedNow = pausedNow
                )
                if (eval.shouldPostAlert) {
                    NoiseGuardNotifier.postWatchdogStoppedAlert(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
