package com.watchtoolkit.app.ui.diagnostics

import android.Manifest
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.crash.CrashGuard
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DiagnosticsScreen(
    openedFromCrashLoop: Boolean = false,
    onOpenSelfTest: () -> Unit,
    onOpenBatteryGuide: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    val settings by app.preferences.hearingSettingsFlow.collectAsStateWithLifecycle(
        initialValue = HearingHealthSettings()
    )
    val pauseReason by app.hearingStore.pauseReason.collectAsStateWithLifecycle()

    var refreshTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshTick++ }

    val watchdogDiag = remember(refreshTick, settings.soundMonitoringEnabled) {
        app.watchdogStore.getDiagnosticsSnapshot()
    }
    var lastCrash by remember(refreshTick) {
        mutableStateOf(CrashGuard.readLastCrash(context))
    }

    val hasMic = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val hasNotif = remember(refreshTick) {
        NoiseGuardNotifier.canPostNotifications(context)
    }
    val isUnrestricted = remember(refreshTick) {
        val pm = context.getSystemService(PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    val stateLabel = when {
        !settings.soundMonitoringEnabled -> "Off"
        !hasMic -> "Needs microphone permission"
        pauseReason != null -> "Paused (${pauseReason?.label})"
        else -> "On (${settings.mode.label})"
    }

    val lastBurstText = if (watchdogDiag.lastBurstEpochMs > 0L) {
        val ts = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(watchdogDiag.lastBurstEpochMs))
        val dbStr = watchdogDiag.lastBurstDbA?.let { "${it.roundToInt()} dBA (approx)" } ?: "--"
        "$ts | $dbStr"
    } else {
        "No burst recorded yet"
    }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
        ) {
            item(key = "diag_header") {
                ListHeader {
                    Text(text = "Diagnostics", color = ToolkitPalette.HearingAccent)
                }
            }

            if (openedFromCrashLoop) {
                item(key = "diag_loop_notice") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(ToolkitPalette.SurfaceHigh)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "Safe Recovery Mode",
                            style = MaterialTheme.typography.titleSmall,
                            color = ToolkitPalette.Warning
                        )
                        Text(
                            text = "Watch Toolkit stopped after repeated crashes within 10s. Review or clear the crash log below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextPrimary
                        )
                    }
                }
            }

            item(key = "diag_monitoring") {
                DiagCard(title = "Noise Guard State") {
                    Text(
                        text = stateLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = ToolkitPalette.TextPrimary
                    )
                    Text(
                        text = "Monitored ${watchdogDiag.monitored24hPercent}% of the last 24 hours",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = ToolkitPalette.HearingAccent
                    )
                    Text(
                        text = "Last burst: $lastBurstText",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = ToolkitPalette.TextSecondary
                    )
                    Text(
                        text = "Pause reason: ${pauseReason?.label ?: "None"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            item(key = "diag_perms_battery") {
                DiagCard(title = "Permissions & Battery") {
                    Text(
                        text = "Mic: ${if (hasMic) "Allowed" else "Denied"} | Alerts: ${if (hasNotif) "Allowed" else "Denied"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasMic && hasNotif) ToolkitPalette.BubbleAccent else ToolkitPalette.Warning
                    )
                    Text(
                        text = "Battery: ${if (isUnrestricted) "Unrestricted" else "Restricted / Optimized"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isUnrestricted) ToolkitPalette.BubbleAccent else ToolkitPalette.Warning
                    )
                    Text(
                        text = "Watchdog streak: ${watchdogDiag.consecutiveBadChecks} bad check(s)",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            item(key = "diag_crash") {
                DiagCard(title = "Last Crash Log") {
                    val crash = lastCrash
                    if (crash == null) {
                        Text(
                            text = "No uncaught crashes recorded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.BubbleAccent
                        )
                    } else {
                        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                            .format(Date(crash.timestampEpochMs))
                        Text(
                            text = "$ts (${crash.threadName})",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = ToolkitPalette.Warning
                        )
                        Text(
                            text = "${crash.exceptionType}: ${crash.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextPrimary
                        )
                        if (crash.stackTrace.isNotBlank()) {
                            Text(
                                text = crash.stackTrace.lineSequence().take(6).joinToString("\n"),
                                style = MaterialTheme.typography.labelSmall,
                                color = ToolkitPalette.TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                CrashGuard.clearCrashLog(context)
                                lastCrash = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(text = "Clear crash log", maxLines = 1)
                        }
                    }
                }
            }

            item(key = "diag_actions") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenSelfTest()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ToolkitPalette.HearingAccent,
                            contentColor = ToolkitPalette.OledBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Open Self-Test", maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenBatteryGuide()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Battery Settings Guide", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(ToolkitPalette.Surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = ToolkitPalette.HearingAccent
        )
        content()
    }
}
