package com.watchtoolkit.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.HearingAlertEvaluator
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.service.NoiseGuardWatchdogReceiver
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun HearingHealthSettingsScreen(
    autoPromptEnable: Boolean = false,
    highlightSwitch: Boolean = false,
    onOpenBatteryGuide: () -> Unit = {},
    onOpenSelfTest: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    val settings by app.preferences.hearingSettingsFlow.collectAsStateWithLifecycle(
        initialValue = HearingHealthSettings()
    )

    var permVersion by remember { mutableIntStateOf(0) }
    val hasMic = remember(permVersion) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    var showMicRationale by remember(autoPromptEnable, hasMic) {
        mutableStateOf(autoPromptEnable && !hasMic)
    }
    var showContinuousWarning by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        permVersion++
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true
        showMicRationale = false
        scope.launch {
            if (micGranted) {
                app.preferences.setOnboardingCompleted(true)
                app.preferences.setSoundMonitoringEnabled(true)
                app.watchdogStore.setMonitoringEnabled(true)
                NoiseGuardService.startMonitoring(context)
            } else {
                app.preferences.setSoundMonitoringEnabled(false)
                app.watchdogStore.setMonitoringEnabled(false)
            }
            TileService.getUpdater(context).requestUpdate(NoiseGuardTileService::class.java)
        }
    }

    val snoozedNow = HearingAlertEvaluator.isSnoozed(
        settings.snoozeUntilEpochMs,
        System.currentTimeMillis()
    )

    LaunchedEffect(showContinuousWarning) {
        if (showContinuousWarning && settings.mode == NoiseGuardMode.ECO) {
            val targetIndex = 3 +
                (if (showMicRationale) 1 else 0) +
                (if (highlightSwitch && !settings.soundMonitoringEnabled) 1 else 0) +
                (if (settings.lastModeRevertNotice.isNotBlank()) 1 else 0)
            listState.animateScrollToItem(targetIndex)
        }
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
            item(key = "hh_header") {
                ListHeader {
                    Text(
                        text = "Hearing Health",
                        color = ToolkitPalette.TextPrimary
                    )
                }
            }

            if (showMicRationale) {
                item(key = "mic_rationale") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(ToolkitPalette.Surface)
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Microphone permission",
                            style = MaterialTheme.typography.titleSmall,
                            color = ToolkitPalette.HearingAccent
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Noise Guard samples 3 s bursts at 16 kHz to estimate dBA and dose. Audio stays on your watch and pauses off-wrist, charging, under 20% battery, Bedtime, and quiet hours.",
                            style = MaterialTheme.typography.bodyExtraSmall,
                            color = ToolkitPalette.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showMicRationale = false },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Cancel", maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    val perms = buildList {
                                        add(Manifest.permission.RECORD_AUDIO)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }.toTypedArray()
                                    permissionLauncher.launch(perms)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ToolkitPalette.HearingAccent,
                                    contentColor = ToolkitPalette.OledBlack
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Allow", maxLines = 1)
                            }
                        }
                    }
                }
            }

            if (highlightSwitch && !settings.soundMonitoringEnabled) {
                item(key = "highlight_prompt") {
                    Text(
                        text = "Turn on Noise Guard below to allow background monitoring.",
                        style = MaterialTheme.typography.labelSmall,
                        color = ToolkitPalette.HearingAccent,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item(key = "sound_monitoring") {
                val switchModifier = if (highlightSwitch) {
                    Modifier
                        .fillMaxWidth()
                        .border(2.dp, ToolkitPalette.HearingAccent, MaterialTheme.shapes.large)
                } else {
                    Modifier.fillMaxWidth()
                }
                SwitchButton(
                    checked = settings.soundMonitoringEnabled && hasMic,
                    onCheckedChange = { enabled ->
                        if (!enabled) {
                            scope.launch {
                                app.preferences.setSoundMonitoringEnabled(false)
                                app.preferences.setNoiseGuardMode(NoiseGuardMode.ECO, 0L)
                                app.watchdogStore.setMonitoringEnabled(false)
                                NoiseGuardWatchdogReceiver.cancel(context)
                                NoiseGuardNotifier.cancelAlertNotifications(context)
                                NoiseGuardService.stopMonitoring(context)
                                TileService.getUpdater(context)
                                    .requestUpdate(NoiseGuardTileService::class.java)
                            }
                        } else if (!hasMic) {
                            showMicRationale = true
                        } else {
                            scope.launch {
                                app.preferences.setOnboardingCompleted(true)
                                app.preferences.setSoundMonitoringEnabled(true)
                                app.watchdogStore.setMonitoringEnabled(true)
                                NoiseGuardService.startMonitoring(context)
                                TileService.getUpdater(context)
                                    .requestUpdate(NoiseGuardTileService::class.java)
                            }
                        }
                    },
                    secondaryLabel = {
                        Text(
                            text = if (hasMic) "16 kHz Adaptive ${settings.mode.label}" else "Needs mic permission",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    label = {
                        Text(text = "Sound monitoring", maxLines = 1)
                    },
                    modifier = switchModifier
                )
            }

            if (settings.lastModeRevertNotice.isNotBlank()) {
                item(key = "mode_revert_notice") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(ToolkitPalette.SurfaceHigh)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Reverted to Eco: ${settings.lastModeRevertNotice}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.Warning
                        )
                        OutlinedButton(
                            onClick = { scope.launch { app.preferences.clearModeRevertNotice() } },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Dismiss", maxLines = 1)
                        }
                    }
                }
            }

            item(key = "noise_guard_mode") {
                val isContinuous = settings.mode == NoiseGuardMode.CONTINUOUS
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (isContinuous) {
                            scope.launch {
                                app.preferences.setNoiseGuardMode(NoiseGuardMode.ECO, 0L)
                                NoiseGuardService.evaluateNow(context)
                                TileService.getUpdater(context)
                                    .requestUpdate(NoiseGuardTileService::class.java)
                            }
                        } else {
                            showContinuousWarning = !showContinuousWarning
                        }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isContinuous) ToolkitPalette.SurfaceHigh else ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = if (isContinuous) ToolkitPalette.Warning else ToolkitPalette.TextSecondary
                    ),
                    secondaryLabel = {
                        Text(
                            text = if (isContinuous) {
                                "Auto-reverts at 1h or <30% battery"
                            } else {
                                "Tap for Continuous option"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Mode: ${settings.mode.label}", maxLines = 1)
                }
            }

            if (showContinuousWarning && settings.mode == NoiseGuardMode.ECO) {
                item(key = "continuous_warning_card") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(ToolkitPalette.SurfaceHigh)
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "High Battery Usage Warning",
                            style = MaterialTheme.typography.labelMedium,
                            color = ToolkitPalette.Warning,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Continuous mode drains watch battery quickly and auto-reverts to Eco after 1 hour or below 30% battery.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showContinuousWarning = false },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Cancel", maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showContinuousWarning = false
                                    scope.launch {
                                        app.preferences.setNoiseGuardMode(
                                            mode = NoiseGuardMode.CONTINUOUS,
                                            startedEpochMs = System.currentTimeMillis()
                                        )
                                        if (settings.soundMonitoringEnabled && hasMic) {
                                            NoiseGuardService.startMonitoring(context)
                                        }
                                        TileService.getUpdater(context)
                                            .requestUpdate(NoiseGuardTileService::class.java)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ToolkitPalette.Warning,
                                    contentColor = ToolkitPalette.OledBlack
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Use Cont", maxLines = 1)
                            }
                        }
                    }
                }
            }

            item(key = "loud_alerts") {
                SwitchButton(
                    checked = settings.loudAlertsEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            app.preferences.setLoudAlertsEnabled(enabled)
                            NoiseGuardService.evaluateNow(context)
                        }
                    },
                    secondaryLabel = {
                        Text(text = "30s Leq or 100 dBA", maxLines = 1)
                    },
                    label = {
                        Text(text = "Loud sound alerts", maxLines = 1)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "threshold_picker") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.Surface)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                app.preferences.setLoudThresholdDb((settings.loudThresholdDb - 5).coerceIn(70, 100))
                            }
                        },
                        enabled = settings.loudThresholdDb > 70,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text("-5", style = MaterialTheme.typography.labelMedium)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${settings.loudThresholdDb} dBA",
                            style = MaterialTheme.typography.titleSmall.tabular(),
                            color = ToolkitPalette.TextPrimary
                        )
                        Text(
                            text = "Alert threshold",
                            style = MaterialTheme.typography.labelSmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                app.preferences.setLoudThresholdDb((settings.loudThresholdDb + 5).coerceIn(70, 100))
                            }
                        },
                        enabled = settings.loudThresholdDb < 100,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text("+5", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            item(key = "daily_limit_alerts") {
                SwitchButton(
                    checked = settings.dailyLimitAlertsEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch { app.preferences.setDailyLimitAlertsEnabled(enabled) }
                    },
                    secondaryLabel = {
                        Text(text = "Notify at 80% and 100%", maxLines = 1)
                    },
                    label = {
                        Text(text = "Daily limit alerts", maxLines = 1)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "quiet_hours") {
                SwitchButton(
                    checked = settings.quietHoursEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            app.preferences.setQuietHoursEnabled(enabled)
                            NoiseGuardService.evaluateNow(context)
                        }
                    },
                    secondaryLabel = {
                        Text(
                            text = String.format(
                                Locale.US,
                                "%02d:00 to %02d:00",
                                settings.quietStartHour,
                                settings.quietEndHour
                            ),
                            maxLines = 1
                        )
                    },
                    label = {
                        Text(text = "Quiet hours", maxLines = 1)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "quiet_hours_window") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val nextStart = (settings.quietStartHour + 1) % 24
                            scope.launch {
                                app.preferences.setQuietHoursWindow(nextStart, settings.quietEndHour)
                                NoiseGuardService.evaluateNow(context)
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = String.format(Locale.US, "Start %02d", settings.quietStartHour),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val nextEnd = (settings.quietEndHour + 1) % 24
                            scope.launch {
                                app.preferences.setQuietHoursWindow(settings.quietStartHour, nextEnd)
                                NoiseGuardService.evaluateNow(context)
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = String.format(Locale.US, "End %02d", settings.quietEndHour),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            maxLines = 1
                        )
                    }
                }
            }

            item(key = "snooze_button") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            if (snoozedNow) {
                                app.preferences.setSnoozeUntil(0L)
                            } else {
                                app.preferences.setSnoozeUntil(System.currentTimeMillis() + 60 * 60_000L)
                                NoiseGuardNotifier.cancelAlertNotifications(context)
                            }
                        }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = if (snoozedNow) "Resume alerts" else "Snooze alerts 1 hour",
                        maxLines = 1
                    )
                }
            }

            item(key = "calibration_offset") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.Surface)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                app.preferences.setCalibrationOffset(settings.calibrationOffsetDb - 1f)
                            }
                        },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text("-1", style = MaterialTheme.typography.labelMedium)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val calLabel = if (settings.hasUserCalibrated) {
                            String.format(Locale.US, "%+.0f dB", settings.calibrationOffsetDb)
                        } else {
                            "Approximate"
                        }
                        Text(
                            text = calLabel,
                            style = MaterialTheme.typography.titleSmall.tabular(),
                            color = ToolkitPalette.TextPrimary
                        )
                        Text(
                            text = "Mic calibration",
                            style = MaterialTheme.typography.labelSmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                app.preferences.setCalibrationOffset(settings.calibrationOffsetDb + 1f)
                            }
                        },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text("+1", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            item(key = "test_alert_btn") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val fired = NoiseGuardNotifier.postTestAlert(context, fromSelfTest = false)
                        Toast.makeText(
                            context,
                            if (fired) "Test alert fired" else "Grant notification permission first",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ToolkitPalette.HearingAccent,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(text = "Test alert", maxLines = 1)
                }
            }

            item(key = "battery_guide_btn") {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenBatteryGuide()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(text = "Battery Unrestricted Guide", maxLines = 1)
                }
            }

            item(key = "self_test_and_diag_row") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenSelfTest()
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Self-Test", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenDiagnostics()
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Diagnostics", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }

            if (settings.hasUserCalibrated) {
                item(key = "reset_calibration") {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            scope.launch { app.preferences.clearCalibrationOffset() }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Reset calibration", maxLines = 1)
                    }
                }
            }
        }
    }
}
