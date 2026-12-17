package com.watchtoolkit.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import kotlinx.coroutines.launch

class NoiseGuardActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SNOOZE_1H = "com.watchtoolkit.app.action.SNOOZE_1H"
        const val ACTION_STOP_NOISE_GUARD = "com.watchtoolkit.app.action.NOTIF_STOP_NOISE_GUARD"
        const val ACTION_THRESHOLD_MINUS_5 = "com.watchtoolkit.app.action.THRESHOLD_MINUS_5"
        const val ACTION_THRESHOLD_PLUS_5 = "com.watchtoolkit.app.action.THRESHOLD_PLUS_5"
        const val ACTION_SET_MODE_ECO = "com.watchtoolkit.app.action.SET_MODE_ECO"
        private const val ONE_HOUR_MS = 60 * 60_000L
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? WatchToolkitApp ?: return
        val action = intent?.action ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                when (action) {
                    ACTION_SNOOZE_1H -> {
                        app.preferences.setSnoozeUntil(System.currentTimeMillis() + ONE_HOUR_MS)
                        NoiseGuardNotifier.cancelAlertNotifications(context)
                        NoiseGuardService.evaluateNow(context)
                    }

                    ACTION_STOP_NOISE_GUARD -> {
                        app.preferences.setSoundMonitoringEnabled(false)
                        app.preferences.setNoiseGuardMode(NoiseGuardMode.ECO, 0L)
                        app.watchdogStore.setMonitoringEnabled(false)
                        NoiseGuardWatchdogReceiver.cancel(context)
                        NoiseGuardNotifier.cancelAlertNotifications(context)
                        NoiseGuardService.stopMonitoring(context)
                        TileService.getUpdater(context)
                            .requestUpdate(NoiseGuardTileService::class.java)
                    }

                    ACTION_THRESHOLD_MINUS_5 -> {
                        val cur = app.preferences.getHearingSettings().loudThresholdDb
                        app.preferences.setLoudThresholdDb((cur - 5).coerceIn(70, 100))
                        NoiseGuardService.evaluateNow(context)
                        TileService.getUpdater(context)
                            .requestUpdate(NoiseGuardTileService::class.java)
                    }

                    ACTION_THRESHOLD_PLUS_5 -> {
                        val cur = app.preferences.getHearingSettings().loudThresholdDb
                        app.preferences.setLoudThresholdDb((cur + 5).coerceIn(70, 100))
                        NoiseGuardService.evaluateNow(context)
                        TileService.getUpdater(context)
                            .requestUpdate(NoiseGuardTileService::class.java)
                    }

                    ACTION_SET_MODE_ECO -> {
                        app.preferences.setNoiseGuardMode(NoiseGuardMode.ECO, 0L)
                        NoiseGuardService.evaluateNow(context)
                        TileService.getUpdater(context)
                            .requestUpdate(NoiseGuardTileService::class.java)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
