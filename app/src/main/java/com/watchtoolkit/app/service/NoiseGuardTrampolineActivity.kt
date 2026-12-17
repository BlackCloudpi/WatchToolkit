package com.watchtoolkit.app.service

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.MainActivity
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.NoiseGuardStartGuard
import com.watchtoolkit.app.core.registry.ToolRegistry
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import kotlinx.coroutines.runBlocking

/**
 * Transparent UI-less trampoline Activity invoked by the Noise Guard Tile / Watchdog / Reboot prompts.
 *
 * Condition 1: Even when exported for Wear OS Tile launchAction, ignores all external intent extras
 * and ONLY starts monitoring when the user has already enabled Sound monitoring AND granted mic permission in-app.
 */
class NoiseGuardTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Intentionally ignore any external intent extras (Condition 1 security guard).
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
