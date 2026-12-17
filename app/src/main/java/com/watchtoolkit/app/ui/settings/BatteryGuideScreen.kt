package com.watchtoolkit.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.ui.theme.ToolkitPalette

@Composable
fun BatteryGuideScreen() {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    fun checkUnrestricted(): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    var isUnrestricted by remember { mutableStateOf(checkUnrestricted()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isUnrestricted = checkUnrestricted()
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
            item(key = "bg_header") {
                ListHeader {
                    Text(text = "Battery Settings", color = ToolkitPalette.HearingAccent)
                }
            }

            item(key = "bg_status") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.Surface)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (isUnrestricted) "Status: Unrestricted" else "Status: Restricted / Optimized",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isUnrestricted) ToolkitPalette.BubbleAccent else ToolkitPalette.Warning
                    )
                    Text(
                        text = if (isUnrestricted) {
                            "Wear OS allows Noise Guard Eco wakeup alarms cleanly in the background."
                        } else {
                            "Wear OS may delay or stop Noise Guard Eco bursts when off-charger."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            item(key = "bg_steps") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.SurfaceLow)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "How to set Unrestricted:",
                        style = MaterialTheme.typography.labelMedium,
                        color = ToolkitPalette.TextPrimary
                    )
                    Text("1. Tap Open App Info below.", style = MaterialTheme.typography.bodySmall, color = ToolkitPalette.TextSecondary)
                    Text("2. Select Battery (or App battery usage).", style = MaterialTheme.typography.bodySmall, color = ToolkitPalette.TextSecondary)
                    Text("3. Choose Unrestricted.", style = MaterialTheme.typography.bodySmall, color = ToolkitPalette.TextSecondary)
                }
            }

            item(key = "bg_open_btn") {
                Spacer(modifier = Modifier.height(2.dp))
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val opened = runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                            )
                            true
                        }.getOrDefault(false)
                        if (!opened) {
                            Toast.makeText(
                                context,
                                "Open watch Settings > Apps > Watch Toolkit > Battery.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ToolkitPalette.HearingAccent,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(text = "Open App Info", maxLines = 1)
                }
            }
        }
    }
}
