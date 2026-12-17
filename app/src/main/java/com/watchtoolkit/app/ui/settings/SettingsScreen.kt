package com.watchtoolkit.app.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.watchtoolkit.app.core.data.BubbleCalibration
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.SampleRateTier
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.data.ToolkitSettings
import com.watchtoolkit.app.service.ToolkitAccessibilityService
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    preferences: ToolkitPreferences,
    onOpenHearingHealth: () -> Unit,
    onOpenSelfTest: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenBatteryGuide: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()

    val settings by preferences.settingsFlow.collectAsStateWithLifecycle(
        initialValue = ToolkitSettings()
    )
    val hearingSettings by preferences.hearingSettingsFlow.collectAsStateWithLifecycle(
        initialValue = HearingHealthSettings()
    )
    val bubbleCalibration by preferences.bubbleCalibrationFlow.collectAsStateWithLifecycle(
        initialValue = BubbleCalibration()
    )
    val a11yConnected by ToolkitAccessibilityService.isServiceConnected.collectAsStateWithLifecycle()
    val a11ySupported = remember(context) {
        ToolkitAccessibilityService.isAccessibilitySettingsSupported(context)
    }

    var permVersion by remember { mutableIntStateOf(0) }
    val hasLocation = remember(permVersion) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        permVersion++
        val granted = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        scope.launch {
            preferences.setTrueNorthEnabled(granted)
        }
    }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
        ) {
            item(key = "settings_header") {
                ListHeader {
                    Text(
                        text = "Settings",
                        color = ToolkitPalette.TextPrimary
                    )
                }
            }

            item(key = "hearing_health_entry") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenHearingHealth()
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.SurfaceHigh,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.HearingAccent
                    ),
                    secondaryLabel = {
                        val stateText = if (hearingSettings.soundMonitoringEnabled) {
                            "On · ${hearingSettings.loudThresholdDb} dBA"
                        } else {
                            "Off · ${hearingSettings.loudThresholdDb} dBA"
                        }
                        Text(text = stateText, maxLines = 1)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Hearing Health", maxLines = 1)
                }
            }

            item(key = "keep_screen_on") {
                SwitchButton(
                    checked = settings.keepScreenOn,
                    onCheckedChange = { enabled ->
                        scope.launch { preferences.setKeepScreenOn(enabled) }
                    },
                    secondaryLabel = {
                        Text(
                            text = if (settings.keepScreenOn) "Active in open tools" else "Follows watch timeout",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    label = {
                        Text(
                            text = "Keep screen on",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "units") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch { preferences.setUseMetricUnits(!settings.useMetricUnits) }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.TextSecondary
                    ),
                    secondaryLabel = {
                        Text(
                            text = if (settings.useMetricUnits) "Metric (m, km/h)" else "Imperial (ft, mph)",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Units", maxLines = 1)
                }
            }

            item(key = "sample_rate") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val next = when (settings.sampleRateTier) {
                            SampleRateTier.SLOW -> SampleRateTier.NORMAL
                            SampleRateTier.NORMAL -> SampleRateTier.FAST
                            SampleRateTier.FAST -> SampleRateTier.SLOW
                        }
                        scope.launch { preferences.setSampleRateTier(next) }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.TextSecondary
                    ),
                    secondaryLabel = {
                        Text(
                            text = "${settings.sampleRateTier.label} (Lab default)",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Sample rate", maxLines = 1)
                }
            }

            item(key = "true_north") {
                SwitchButton(
                    checked = settings.trueNorthEnabled && hasLocation,
                    onCheckedChange = { checked ->
                        if (!checked) {
                            scope.launch { preferences.setTrueNorthEnabled(false) }
                        } else if (hasLocation) {
                            scope.launch { preferences.setTrueNorthEnabled(true) }
                        } else {
                            locationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.ACCESS_FINE_LOCATION
                                )
                            )
                        }
                    },
                    secondaryLabel = {
                        Text(
                            text = if (hasLocation) "Location allowed" else "Needs location permission",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    label = {
                        Text(
                            text = "True North",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "bubble_reset") {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch { preferences.clearBubbleCalibration() }
                    },
                    enabled = bubbleCalibration.isCalibrated,
                    secondaryLabel = {
                        Text(
                            text = if (bubbleCalibration.isCalibrated) "Offset saved" else "Factory zero",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Reset bubble zero",
                        maxLines = 1
                    )
                }
            }

            item(key = "a11y_status") {
                if (a11ySupported) {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary,
                            secondaryContentColor = ToolkitPalette.TextSecondary
                        ),
                        secondaryLabel = {
                            Text(
                                text = if (a11yConnected) "Enabled (Lock & Screenshot ready)" else "Off · Tap to enable",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Accessibility Service",
                            maxLines = 1
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(ToolkitPalette.SurfaceLow)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = "Lock Screen & Screenshot",
                            style = MaterialTheme.typography.labelMedium,
                            color = ToolkitPalette.TextPrimary,
                            maxLines = 1
                        )
                        Text(
                            text = "Hidden: Accessibility settings are not supported on this watch.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }
                }
            }
            item(key = "self_test_entry") {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenSelfTest()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Self-Test", maxLines = 1)
                }
            }

            item(key = "diagnostics_entry") {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenDiagnostics()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Diagnostics", maxLines = 1)
                }
            }

            item(key = "battery_guide_entry") {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenBatteryGuide()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Battery Settings", maxLines = 1)
                }
            }

            item(key = "developer_info") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.SurfaceLow)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "Developer",
                        style = MaterialTheme.typography.labelMedium,
                        color = ToolkitPalette.TextPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = androidx.compose.ui.res.stringResource(com.watchtoolkit.app.R.string.developer_name),
                        style = MaterialTheme.typography.bodySmall,
                        color = ToolkitPalette.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
