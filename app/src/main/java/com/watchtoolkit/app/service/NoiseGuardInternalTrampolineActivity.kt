package com.watchtoolkit.app.service

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.MainActivity
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.NoiseGuardStartGuard
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.core.registry.ToolRegistry
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import kotlinx.coroutines.runBlocking

/**
 * Non-exported transparent trampoline Activity triggered strictly by internal app PendingIntents
 * (notification Start/Resume and Eco->Continuous switch) so every mic start enters from a foreground Activity.
 */
class NoiseGuardInternalTrampolineActivity : Activity() {
    companion object {
        const val ACTION_INTERNAL_RESUME = "com.watchtoolkit.app.internal.RESUME_NOISE_GUARD"
        const val ACTION_INTERNAL_SWITCH_CONTINUOUS = "com.watchtoolkit.app.internal.SWITCH_CONTINUOUS"

        fun createResumeIntent(context: Context): Intent =
            Intent(context, NoiseGuardInternalTrampolineActivity::class.java).apply {
                action = ACTION_INTERNAL_RESUME
            }

        fun createSwitchContinuousIntent(context: Context): Intent =
            Intent(context, NoiseGuardInternalTrampolineActivity::class.java).apply {
                action = ACTION_INTERNAL_SWITCH_CONTINUOUS
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = applicationContext as? WatchToolkitApp
        if (app == null) {
            finishSilently()
            return
        }

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val settings = runBlocking { app.preferences.getHearingSettings() }

        val started = if (NoiseGuardStartGuard.canStartMonitoring(settings.soundMonitoringEnabled, hasMic)) {
            runBlocking {
                if (intent?.action == ACTION_INTERNAL_SWITCH_CONTINUOUS) {
                    app.preferences.setNoiseGuardMode(
                        mode = NoiseGuardMode.CONTINUOUS,
                        startedEpochMs = System.currentTimeMillis(),
                        revertNotice = ""
                    )
                }
            }
            runCatching {
                NoiseGuardService.startMonitoring(applicationContext)
                TileService.getUpdater(applicationContext)
                    .requestUpdate(NoiseGuardTileService::class.java)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (!started) {
            val fallback = Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_TOOL_ROUTE, ToolRegistry.ROUTE_HEARING_SETTINGS)
                putExtra(MainActivity.EXTRA_HIGHLIGHT_SWITCH, true)
            }
            startActivity(fallback)
        }

        finishSilently()
    }

    @Suppress("DEPRECATION")
    private fun finishSilently() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }
}
