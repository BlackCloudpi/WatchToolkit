package com.watchtoolkit.app.ui.diagnostics

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.crash.CrashGuard
import com.watchtoolkit.app.core.diagnostics.SelfTestCheckResult
import com.watchtoolkit.app.core.diagnostics.SelfTestFixAction
import com.watchtoolkit.app.core.diagnostics.SelfTestReport
import com.watchtoolkit.app.core.diagnostics.SelfTestStatus
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SelfTestScreen(
    onOpenBatteryGuide: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<SelfTestReport?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        scope.launch {
            running = true
            try {
                report = executeSelfTestSuite(context, app)
            } finally {
                running = false
            }
        }
    }

    fun handleFix(action: SelfTestFixAction) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (action) {
            SelfTestFixAction.GRANT_MIC_PERMISSION -> {
                permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
            SelfTestFixAction.GRANT_NOTIFICATION_PERMISSION -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                } else {
                    openChannelSettings(context)
                }
            }
            SelfTestFixAction.OPEN_ALERT_CHANNEL_SETTINGS -> openChannelSettings(context)
            SelfTestFixAction.OPEN_BATTERY_SETTINGS -> onOpenBatteryGuide()
            SelfTestFixAction.OPEN_APP_INFO -> {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                    )
                }
            }
            SelfTestFixAction.OPEN_DIAGNOSTICS -> onOpenDiagnostics()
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
            item(key = "st_header") {
                ListHeader {
                    Text(text = "Self-Test", color = ToolkitPalette.HearingAccent)
                }
            }

            item(key = "st_run_btn") {
                Button(
                    onClick = {
                        if (running) return@Button
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            running = true
                            try {
                                report = executeSelfTestSuite(context, app)
                            } finally {
                                running = false
                            }
                        }
                    },
                    enabled = !running,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ToolkitPalette.HearingAccent,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = if (running) "Running checks..." else "Run Self-Test",
                        maxLines = 1
                    )
                }
            }

            val currentReport = report
            if (currentReport == null && !running) {
                item(key = "st_hint") {
                    Text(
                        text = "Checks sensors & rates, 16 kHz mic burst, alert channel, foreground service, permissions, battery mode, storage, tiles & crash log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ToolkitPalette.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            if (currentReport != null) {
                item(key = "st_summary") {
                    val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(currentReport.completedEpochMs))
                    Text(
                        text = "${currentReport.passCount} Pass | ${currentReport.warnCount} Warn | ${currentReport.failCount} Fail ($timeFmt)",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = if (currentReport.failCount > 0) ToolkitPalette.Error else ToolkitPalette.BubbleAccent,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                items(currentReport.results, key = { it.id }) { check ->
                    SelfTestResultCard(
                        item = check,
                        onFix = { action -> handleFix(action) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SelfTestResultCard(
    item: SelfTestCheckResult,
    onFix: (SelfTestFixAction) -> Unit
) {
    val badgeColor = when (item.status) {
        SelfTestStatus.PASS -> ToolkitPalette.BubbleAccent
        SelfTestStatus.WARN -> ToolkitPalette.Warning
        SelfTestStatus.FAIL -> ToolkitPalette.Error
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(ToolkitPalette.Surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelMedium,
                color = ToolkitPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = item.status.label,
                style = MaterialTheme.typography.labelSmall,
                color = badgeColor,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = item.detail,
            style = MaterialTheme.typography.bodySmall,
            color = ToolkitPalette.TextSecondary
        )
        if (item.fixAction != null && item.fixLabel != null && item.status != SelfTestStatus.PASS) {
            Spacer(modifier = Modifier.height(2.dp))
            OutlinedButton(
                onClick = { onFix(item.fixAction) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text(text = item.fixLabel, maxLines = 1)
            }
        }
    }
}

private suspend fun executeSelfTestSuite(
    context: Context,
    app: WatchToolkitApp
): SelfTestReport = withContext(Dispatchers.Default) {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val testWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchToolkit:SelfTest")?.apply {
        setReferenceCounted(false)
    }

    val results = mutableListOf<SelfTestCheckResult>()

    // Condition 5: Always release test wakeLock (and AudioRecord inside soundCapture) in finally.
    try {
        testWakeLock?.acquire(15_000L)

        // 1. Sensors & sampling rates
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val checkedTypes = listOf(
            "Acc" to Sensor.TYPE_ACCELEROMETER,
            "Gyro" to Sensor.TYPE_GYROSCOPE,
            "Mag" to Sensor.TYPE_MAGNETIC_FIELD,
            "Grav" to Sensor.TYPE_GRAVITY,
            "Light" to Sensor.TYPE_LIGHT,
            "Baro" to Sensor.TYPE_PRESSURE,
            "OffBody" to Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT
        )
        val present = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for ((name, type) in checkedTypes) {
            val s = sm?.getDefaultSensor(type)
            if (s != null) {
                val hz = if (s.minDelay > 0) "${(1_000_000f / s.minDelay).toInt()}Hz" else "on-chg"
                present.add("$name($hz)")
            } else {
                missing.add(name)
            }
        }
        results.add(
            SelfTestCheckResult(
                id = "sensors",
                title = "Sensors & Rates",
                status = when {
                    present.isEmpty() -> SelfTestStatus.FAIL
                    missing.isNotEmpty() -> SelfTestStatus.WARN
                    else -> SelfTestStatus.PASS
                },
                detail = if (missing.isEmpty()) {
                    present.joinToString(", ")
                } else {
                    "Found: ${present.joinToString(", ")} | Absent: ${missing.joinToString(", ")}"
                }
            )
        )

        // 2. Permissions
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hasNotif = NoiseGuardNotifier.canPostNotifications(context)
        val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        results.add(
            SelfTestCheckResult(
                id = "permissions",
                title = "Permissions",
                status = when {
                    !hasMic -> SelfTestStatus.FAIL
                    !hasNotif -> SelfTestStatus.WARN
                    else -> SelfTestStatus.PASS
                },
                detail = "Mic: ${if (hasMic) "OK" else "Denied"} | Notif: ${if (hasNotif) "OK" else "Denied"} | Loc(opt): ${if (hasLoc) "OK" else "Off"}",
                fixAction = if (!hasMic) SelfTestFixAction.GRANT_MIC_PERMISSION else if (!hasNotif) SelfTestFixAction.GRANT_NOTIFICATION_PERMISSION else null,
                fixLabel = if (!hasMic) "Grant Mic" else if (!hasNotif) "Allow Alerts" else null
            )
        )

        // 3. Microphone burst sanity test (Condition 5: AudioRecord & wakeLock released in finally)
        val micResult = if (!hasMic) {
            SelfTestCheckResult(
                id = "mic_burst",
                title = "Mic Burst (16 kHz)",
                status = SelfTestStatus.FAIL,
                detail = "Microphone permission needed to capture audio.",
                fixAction = SelfTestFixAction.GRANT_MIC_PERMISSION,
                fixLabel = "Grant Mic"
            )
        } else {
            val settings = app.preferences.getHearingSettings()
            val outcome = app.captureCoordinator.runSelfTestBurst16kHz(
                calibrationOffsetDb = settings.calibrationOffsetDb,
                wakeLock = null
            )
            SelfTestCheckResult(
                id = "mic_burst",
                title = "Mic Burst (16 kHz)",
                status = if (outcome.success) SelfTestStatus.PASS else SelfTestStatus.FAIL,
                detail = outcome.detail,
                fixAction = if (outcome.success) null else SelfTestFixAction.OPEN_APP_INFO,
                fixLabel = if (outcome.success) null else "Open App Info"
            )
        }
        results.add(micResult)

        // 4. Notification channel + real test alert
        val blocked = NoiseGuardNotifier.isAlertChannelBlocked(context)
        val postedTest = if (hasNotif && !blocked) {
            NoiseGuardNotifier.postTestAlert(context, fromSelfTest = true)
        } else {
            false
        }
        results.add(
            SelfTestCheckResult(
                id = "notif_channel",
                title = "Alert Channel & Vibration",
                status = when {
                    !hasNotif -> SelfTestStatus.FAIL
                    blocked -> SelfTestStatus.WARN
                    postedTest -> SelfTestStatus.PASS
                    else -> SelfTestStatus.FAIL
                },
                detail = when {
                    !hasNotif -> "Notifications blocked in app permissions."
                    blocked -> "Alert channel muted by user/system."
                    postedTest -> "High-priority test alert fired."
                    else -> "Could not post test alert."
                },
                fixAction = if (!hasNotif) SelfTestFixAction.GRANT_NOTIFICATION_PERMISSION else if (blocked) SelfTestFixAction.OPEN_ALERT_CHANNEL_SETTINGS else null,
                fixLabel = if (!hasNotif) "Allow Alerts" else if (blocked) "Channel Settings" else null
            )
        )

        // 5. Foreground service start and stop check
        val fgsResult = if (!hasMic) {
            SelfTestCheckResult(
                id = "fgs",
                title = "Foreground Service",
                status = SelfTestStatus.WARN,
                detail = "Grant mic permission first to verify microphone FGS start/stop.",
                fixAction = SelfTestFixAction.GRANT_MIC_PERMISSION,
                fixLabel = "Grant Mic"
            )
        } else {
            val beforeMs = SystemClock.elapsedRealtime()
            val startedOk = runCatching {
                NoiseGuardService.runSelfTestPing(context)
                true
            }.getOrDefault(false)
            var acked = false
            if (startedOk) {
                for (i in 0..10) {
                    delay(100L)
                    if (NoiseGuardService.getLastSelfTestAckElapsedMs(context) >= beforeMs) {
                        acked = true
                        break
                    }
                }
            }
            SelfTestCheckResult(
                id = "fgs",
                title = "Foreground Service",
                status = if (acked) SelfTestStatus.PASS else SelfTestStatus.FAIL,
                detail = if (acked) "FGS start/stop verified cleanly." else "Foreground service did not confirm start.",
                fixAction = if (acked) null else SelfTestFixAction.OPEN_BATTERY_SETTINGS,
                fixLabel = if (acked) null else "Battery Settings"
            )
        }
        results.add(fgsResult)

        // 6. Battery restriction status
        val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        results.add(
            SelfTestCheckResult(
                id = "battery",
                title = "Battery Restriction",
                status = if (unrestricted) SelfTestStatus.PASS else SelfTestStatus.WARN,
                detail = if (unrestricted) "Unrestricted (background alarms allowed)." else "Restricted/Optimized; Eco bursts may be delayed.",
                fixAction = if (unrestricted) null else SelfTestFixAction.OPEN_BATTERY_SETTINGS,
                fixLabel = if (unrestricted) null else "Set Unrestricted"
            )
        )

        // 7. Storage write & read verification
        val storageOk = runCatching {
            val probe = File(context.filesDir, "self_test_probe.tmp")
            val token = "probe_${System.currentTimeMillis()}"
            try {
                probe.writeText(token)
                probe.readText() == token
            } finally {
                if (probe.exists()) probe.delete()
            }
        }.getOrDefault(false)
        results.add(
            SelfTestCheckResult(
                id = "storage",
                title = "Storage Write & Read",
                status = if (storageOk) SelfTestStatus.PASS else SelfTestStatus.FAIL,
                detail = if (storageOk) "Verified local write, read, and cleanup." else "Could not write test file on watch storage."
            )
        )

        // 8. Tile registration
        val tileIntent = Intent(TileService.ACTION_BIND_TILE_PROVIDER).setPackage(context.packageName)
        @Suppress("DEPRECATION")
        val resolvedTiles = context.packageManager.queryIntentServices(tileIntent, 0)
        val enabledTiles = resolvedTiles.count { ri ->
            val cn = ComponentName(context.packageName, ri.serviceInfo.name)
            val state = context.packageManager.getComponentEnabledSetting(cn)
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        results.add(
            SelfTestCheckResult(
                id = "tiles",
                title = "Tile Registration",
                status = if (enabledTiles > 0) SelfTestStatus.PASS else SelfTestStatus.FAIL,
                detail = "$enabledTiles Wear OS tiles registered and enabled."
            )
        )

        // 9. Last crash log
        val lastCrash = CrashGuard.readLastCrash(context)
        results.add(
            SelfTestCheckResult(
                id = "crash_log",
                title = "Last Crash Log",
                status = if (lastCrash == null) SelfTestStatus.PASS else SelfTestStatus.WARN,
                detail = if (lastCrash == null) {
                    "No uncaught crashes recorded."
                } else {
                    val dt = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(lastCrash.timestampEpochMs))
                    "Crash logged $dt (${lastCrash.exceptionType})."
                },
                fixAction = if (lastCrash == null) null else SelfTestFixAction.OPEN_DIAGNOSTICS,
                fixLabel = if (lastCrash == null) null else "Open Diagnostics"
            )
        )
    } finally {
        try {
            if (testWakeLock?.isHeld == true) {
                testWakeLock.release()
            }
        } catch (_: Exception) {
        }
    }

    SelfTestReport(
        completedEpochMs = System.currentTimeMillis(),
        results = results
    )
}

private fun openChannelSettings(context: Context) {
    NoiseGuardNotifier.ensureChannels(context)
    val launched = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, NoiseGuardNotifier.CHANNEL_ALERTS)
            }
        )
        true
    }.getOrDefault(false)
    if (!launched) {
        Toast.makeText(context, "Check watch Notification settings.", Toast.LENGTH_SHORT).show()
    }
}
