package com.watchtoolkit.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.watchtoolkit.app.WatchToolkitApp
import kotlinx.coroutines.launch

class BootReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val app = context.applicationContext as? WatchToolkitApp ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val settings = app.preferences.getHearingSettings()
                if (settings.soundMonitoringEnabled) {
                    app.watchdogStore.setMonitoringEnabled(true)
                    NoiseGuardWatchdogReceiver.schedule(context)
                    NoiseGuardNotifier.postRebootReminder(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
