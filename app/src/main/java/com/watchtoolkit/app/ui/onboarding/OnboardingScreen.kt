package com.watchtoolkit.app.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    var permVersion by remember { mutableIntStateOf(0) }
    val hasMic = remember(permVersion) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val hasNotif = remember(permVersion) {
        NoiseGuardNotifier.canPostNotifications(context)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permVersion++
    }

    fun requestPermissions() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permLauncher.launch(perms)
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
            item(key = "ob_header") {
                ListHeader {
                    Text(
                        text = "Noise Guard",
                        color = ToolkitPalette.HearingAccent
                    )
                }
            }

            item(key = "ob_intro") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.Surface)
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Private on-watch protection",
                        style = MaterialTheme.typography.titleSmall,
                        color = ToolkitPalette.TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Samples short 16 kHz Eco bursts with zero audio saved and auto-pauses off-wrist, charging, under 20% battery, Bedtime & quiet hours.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ToolkitPalette.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Mic: ${if (hasMic) "Allowed" else "Needed"} | Alerts: ${if (hasNotif) "Allowed" else "Needed"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasMic && hasNotif) ToolkitPalette.BubbleAccent else ToolkitPalette.Warning,
                        textAlign = TextAlign.Center
                    )
                }
            }

            if (!hasMic || !hasNotif) {
                item(key = "ob_grant") {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            requestPermissions()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ToolkitPalette.HearingAccent,
                            contentColor = ToolkitPalette.OledBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Allow Mic & Alerts", maxLines = 1)
                    }
                }
            }

            item(key = "ob_turn_on") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!hasMic) {
                            requestPermissions()
                        } else {
                            scope.launch {
                                app.preferences.setOnboardingCompleted(true)
                                app.preferences.setSoundMonitoringEnabled(true)
                                app.preferences.setNoiseGuardMode(NoiseGuardMode.ECO, 0L)
                                app.watchdogStore.setMonitoringEnabled(true)
                                runCatching { NoiseGuardService.startMonitoring(context) }
                                TileService.getUpdater(context)
                                    .requestUpdate(NoiseGuardTileService::class.java)
                                onFinished()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hasMic) ToolkitPalette.BubbleAccent else ToolkitPalette.SurfaceHigh,
                        contentColor = if (hasMic) ToolkitPalette.OledBlack else ToolkitPalette.TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = if (hasMic) "Turn On Noise Guard" else "Enable After Permission",
                        maxLines = 1
                    )
                }
            }

            item(key = "ob_skip") {
                Spacer(modifier = Modifier.height(2.dp))
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            app.preferences.setOnboardingCompleted(true)
                            onFinished()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(text = "Not now (Skip)", maxLines = 1)
                }
            }
        }
    }
}
