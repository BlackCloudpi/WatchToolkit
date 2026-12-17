package com.watchtoolkit.app.tiles

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.material3.CardDefaults.filledTonalCardColors
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.iconDataCard
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.loadAction
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import com.watchtoolkit.app.MainActivity
import com.watchtoolkit.app.R
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.NoiseGuardStartGuard
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.registry.ToolRegistry
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.service.NoiseGuardTrampolineActivity
import com.watchtoolkit.app.service.NoiseGuardWatchdogReceiver
import kotlin.math.roundToInt

private const val NOISE_GUARD_ACCENT = 0xFF38BDF8L
private const val CLICK_DISABLE_NOISE_GUARD = "disable_noise_guard"

class NoiseGuardTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(NOISE_GUARD_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val app = applicationContext as WatchToolkitApp
        val prefs = app.preferences
        var settings = prefs.getHearingSettings()
        val hasMic = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (requestParams.currentState.lastClickableId == CLICK_DISABLE_NOISE_GUARD) {
            prefs.setSoundMonitoringEnabled(false)
            app.watchdogStore.setMonitoringEnabled(false)
            NoiseGuardWatchdogReceiver.cancel(applicationContext)
            NoiseGuardNotifier.cancelAlertNotifications(applicationContext)
            NoiseGuardService.stopMonitoring(applicationContext)
            settings = settings.copy(soundMonitoringEnabled = false)
        }

        val report = app.hearingStore.getSnapshot()
        val pauseReason = app.hearingStore.pauseReason.value
        val doseInt = report.today.dosePercent.roundToInt()

        val canTrampolineStart = NoiseGuardStartGuard.canStartMonitoring(
            soundMonitoringEnabledInApp = settings.soundMonitoringEnabled,
            hasMicPermission = hasMic
        )
        val isRunning = NoiseGuardService.isServiceRunning
        val needsResume = canTrampolineStart && (!isRunning || pauseReason != null)

        val titleStatus = when {
            !settings.soundMonitoringEnabled -> "Off"
            !hasMic -> "Needs mic"
            pauseReason != null -> "Paused: ${pauseReason.label}"
            !isRunning -> "Paused: Tap Resume"
            else -> "On · ${settings.mode.label}"
        }
        val subtitle = "Est. dose $doseInt%"

        val openReportClickable = launchToolClickable(applicationContext, ToolId.HEARING)

        val root = primaryLayout(
            titleSlot = {
                text(
                    text = "Noise Guard".layoutString,
                    typography = Typography.TITLE_SMALL,
                    color = NOISE_GUARD_ACCENT.argb,
                    maxLines = 1
                )
            },
            mainSlot = {
                iconDataCard(
                    onClick = openReportClickable,
                    title = {
                        text(
                            text = titleStatus.layoutString,
                            typography = Typography.TITLE_MEDIUM,
                            maxLines = 1
                        )
                    },
                    content = {
                        text(
                            text = subtitle.layoutString,
                            typography = Typography.BODY_SMALL,
                            maxLines = 1
                        )
                    },
                    secondaryIcon = {
                        icon(
                            resource = imageResource(androidImageResource(R.drawable.ic_tile_noise_guard)),
                            tintColor = NOISE_GUARD_ACCENT.argb
                        )
                    },
                    width = expand(),
                    height = expand(),
                    colors = filledTonalCardColors()
                )
            },
            bottomSlot = {
                // Condition 1: When monitoring is enabled and mic is granted, launch exported trampoline
                // with zero extras to resume/start FGS; when disabled/missing mic, open Hearing screen with switch highlighted.
                val bottomClickable = if (needsResume) {
                    val resumeAction = ActionBuilders.launchAction(
                        ComponentName(applicationContext, NoiseGuardTrampolineActivity::class.java)
                    )
                    clickable(action = resumeAction, id = "trampoline_resume_noise_guard")
                } else if (settings.soundMonitoringEnabled && hasMic) {
                    clickable(action = loadAction(), id = CLICK_DISABLE_NOISE_GUARD)
                } else {
                    val enableAction = ActionBuilders.launchAction(
                        ComponentName(applicationContext, MainActivity::class.java),
                        mapOf(
                            MainActivity.EXTRA_TOOL_ROUTE to ActionBuilders.stringExtra(ToolRegistry.ROUTE_HEARING_SETTINGS),
                            MainActivity.EXTRA_HIGHLIGHT_SWITCH to ActionBuilders.booleanExtra(true)
                        )
                    )
                    clickable(action = enableAction, id = "open_noise_guard_enable")
                }
                val buttonText = when {
                    needsResume -> "Resume"
                    settings.soundMonitoringEnabled && hasMic -> "Turn Off"
                    else -> "Turn On"
                }
                textEdgeButton(onClick = bottomClickable) {
                    text(text = buttonText.layoutString)
                }
            }
        )

        return tile(timeline = Timeline.fromLayoutElement(root))
    }
}
