package com.watchtoolkit.app.ui.home

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.SwitchButtonDefaults
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.HearingReportSnapshot
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.core.data.NoiseGuardPauseReason
import com.watchtoolkit.app.core.data.TileSnapshots
import com.watchtoolkit.app.core.data.TodayHearingReport
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.lab.LabCategory
import com.watchtoolkit.app.core.math.LuxClassifier
import com.watchtoolkit.app.core.registry.ToolRegistry
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.service.NoiseGuardWatchdogReceiver
import com.watchtoolkit.app.service.ToolkitAccessibilityService
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import com.watchtoolkit.app.ui.icons.ToolkitIcons
import com.watchtoolkit.app.ui.lab.LabCatalog
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private data class HomeHardwareCaps(
    val a11ySupported: Boolean = false,
    val hasCompass: Boolean = true,
    val hasBubble: Boolean = true,
    val hasLight: Boolean = true,
    val labCategoryCounts: List<Pair<LabCategory, Int>> = emptyList()
)

private data class ToolVisualMeta(
    val toolId: ToolId,
    val icon: ImageVector,
    val accent: Color
)

private val toolVisuals = listOf(
    ToolVisualMeta(ToolId.COMPASS, ToolkitIcons.Compass, ToolkitPalette.CompassAccent),
    ToolVisualMeta(ToolId.BUBBLE, ToolkitIcons.BubbleLevel, ToolkitPalette.BubbleAccent),
    ToolVisualMeta(ToolId.LUX, ToolkitIcons.LuxMeter, ToolkitPalette.LuxAccent),
    ToolVisualMeta(ToolId.SOUND, ToolkitIcons.SoundMeter, ToolkitPalette.SoundAccent),
    ToolVisualMeta(ToolId.HEARING, ToolkitIcons.HearingReport, ToolkitPalette.HearingAccent),
    ToolVisualMeta(ToolId.DICE, ToolkitIcons.Dice, ToolkitPalette.DiceAccent),
    ToolVisualMeta(ToolId.COIN, ToolkitIcons.Coin, ToolkitPalette.CoinAccent),
    ToolVisualMeta(ToolId.COUNTER, ToolkitIcons.Counter, ToolkitPalette.CounterAccent),
    ToolVisualMeta(ToolId.SOS, ToolkitIcons.Sos, ToolkitPalette.SosAccent)
)

@Composable
fun HomeScreen(
    preferences: ToolkitPreferences,
    sensorRepository: ToolkitSensorRepository,
    showCrashBanner: Boolean = false,
    onDismissCrashBanner: () -> Unit = {},
    onOpenTool: (ToolId) -> Unit,
    onOpenGraphingCalc: () -> Unit,
    onOpenLabCategory: (LabCategory) -> Unit,
    onOpenSavedCsvs: () -> Unit,
    onOpenSelfTest: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenHearingSettings: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    var permVersion by remember { mutableIntStateOf(0) }
    val hasMicPermission = remember(permVersion) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        permVersion++
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            scope.launch {
                app.preferences.setOnboardingCompleted(true)
                app.preferences.setSoundMonitoringEnabled(true)
                app.watchdogStore.setMonitoringEnabled(true)
                runCatching { NoiseGuardService.startMonitoring(context) }
                TileService.getUpdater(context).requestUpdate(NoiseGuardTileService::class.java)
            }
        }
    }

    var postFrameReady by remember { mutableStateOf(false) }
    var hardwareCaps by remember { mutableStateOf(HomeHardwareCaps()) }

    LaunchedEffect(sensorRepository) {
        withFrameNanos { }
        postFrameReady = true
        hardwareCaps = withContext(Dispatchers.Default) {
            HomeHardwareCaps(
                a11ySupported = ToolkitAccessibilityService.isAccessibilitySettingsSupported(context),
                hasCompass = sensorRepository.hasCompassSensor(),
                hasBubble = sensorRepository.hasBubbleSensor(),
                hasLight = sensorRepository.hasLightSensor(),
                labCategoryCounts = LabCategory.entries.mapNotNull { category ->
                    val supported = ExperimentId.byCategory(category)
                        .count { sensorRepository.isExperimentSupported(it) }
                    if (supported > 0) category to supported else null
                }
            )
        }
    }

    val defaultFavorites = remember { listOf(ToolId.COMPASS, ToolId.BUBBLE, ToolId.SOUND) }
    val emptyHearingSnapshot = remember {
        HearingReportSnapshot(
            today = TodayHearingReport(dateIso = ""),
            weekly = emptyList()
        )
    }

    val favorites by if (postFrameReady) {
        preferences.topFavoritesFlow.collectAsStateWithLifecycle(initialValue = defaultFavorites)
    } else {
        remember { mutableStateOf(defaultFavorites) }
    }
    val snapshots by if (postFrameReady) {
        preferences.tileSnapshotsFlow.collectAsStateWithLifecycle(initialValue = TileSnapshots())
    } else {
        remember { mutableStateOf(TileSnapshots()) }
    }
    val hearingSettings by if (postFrameReady) {
        preferences.hearingSettingsFlow.collectAsStateWithLifecycle(initialValue = HearingHealthSettings())
    } else {
        remember { mutableStateOf(HearingHealthSettings()) }
    }
    val hearingSnapshot by if (postFrameReady) {
        app.hearingStore.reportFlow.collectAsStateWithLifecycle(initialValue = emptyHearingSnapshot)
    } else {
        remember { mutableStateOf(emptyHearingSnapshot) }
    }
    val pauseReason by app.hearingStore.pauseReason.collectAsStateWithLifecycle()
    val a11yConnected by ToolkitAccessibilityService.isServiceConnected.collectAsStateWithLifecycle()
    val a11ySupported = hardwareCaps.a11ySupported
    val hasCompass = hardwareCaps.hasCompass
    val hasBubble = hardwareCaps.hasBubble
    val hasLight = hardwareCaps.hasLight
    val labCategoryCounts = hardwareCaps.labCategoryCounts

    val enabledQuickIds = remember { ToolRegistry.enabledQuickTools().toSet() }
    val enabledVisuals = remember(enabledQuickIds) {
        toolVisuals.filter { it.toolId in enabledQuickIds }
    }
    val metaById = remember(enabledVisuals) { enabledVisuals.associateBy { it.toolId } }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
        ) {
            item(key = "header_app") {
                ListHeader {
                    Text(
                        text = "Watch Toolkit",
                        color = ToolkitPalette.TextPrimary
                    )
                }
            }

            if (showCrashBanner) {
                item(key = "crash_recovery_banner") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(ToolkitPalette.SurfaceHigh)
                            .clickable {
                                onDismissCrashBanner()
                                onOpenDiagnostics()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Recovered from an error",
                            style = MaterialTheme.typography.labelMedium,
                            color = ToolkitPalette.Warning
                        )
                        Text(
                            text = "Tap to open Diagnostics and view the saved crash log.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextPrimary
                        )
                    }
                }
            }

            item(key = "home_noise_guard_card") {
                val isGuardOn = hearingSettings.soundMonitoringEnabled && hasMicPermission
                val doseInt = hearingSnapshot.today.dosePercent.roundToInt()
                val guardStatus = when {
                    !hasMicPermission -> "Needs mic permission"
                    !hearingSettings.soundMonitoringEnabled -> "Off | Est. dose $doseInt%"
                    pauseReason != null -> "Paused (${pauseReason?.label}) | $doseInt%"
                    else -> "On (${hearingSettings.mode.label}) | Est. dose $doseInt%"
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SwitchButton(
                        checked = isGuardOn,
                        onCheckedChange = { enable ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (enable && !hasMicPermission) {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                micPermLauncher.launch(perms)
                            } else {
                                scope.launch {
                                    app.preferences.setOnboardingCompleted(true)
                                    app.preferences.setSoundMonitoringEnabled(enable)
                                    app.watchdogStore.setMonitoringEnabled(enable)
                                    if (enable) {
                                        runCatching { NoiseGuardService.startMonitoring(context) }
                                    } else {
                                        app.preferences.setNoiseGuardMode(NoiseGuardMode.ECO, 0L)
                                        NoiseGuardWatchdogReceiver.cancel(context)
                                        NoiseGuardNotifier.cancelAlertNotifications(context)
                                        NoiseGuardService.stopMonitoring(context)
                                    }
                                    TileService.getUpdater(context)
                                        .requestUpdate(NoiseGuardTileService::class.java)
                                }
                            }
                        },
                        colors = SwitchButtonDefaults.switchButtonColors(
                            checkedContainerColor = ToolkitPalette.SurfaceHigh,
                            checkedContentColor = ToolkitPalette.TextPrimary,
                            checkedSecondaryContentColor = ToolkitPalette.HearingAccent,
                            uncheckedContainerColor = ToolkitPalette.Surface,
                            uncheckedContentColor = ToolkitPalette.TextPrimary,
                            uncheckedSecondaryContentColor = ToolkitPalette.TextSecondary
                        ),
                        label = {
                            Text(text = "Noise Guard", maxLines = 1)
                        },
                        secondaryLabel = {
                            Text(
                                text = guardStatus,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenTool(ToolId.HEARING)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Report", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenHearingSettings()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Guard Cfg", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }

            item(key = "favorites_row") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (fav in favorites) {
                        val meta = metaById[fav] ?: continue
                        FavoriteQuickButton(
                            title = fav.shortTitle,
                            icon = meta.icon,
                            accent = meta.accent,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenTool(fav)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item(key = "header_quick_tools") {
                ListHeader {
                    Text(
                        text = "Quick Tools",
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            items(
                items = enabledVisuals,
                key = { it.toolId.route }
            ) { item ->
                val subtitle = toolSubtitle(
                    toolId = item.toolId,
                    snapshots = snapshots,
                    hearingSettings = hearingSettings,
                    hearingSnapshot = hearingSnapshot,
                    pauseReason = pauseReason,
                    hasCompass = hasCompass,
                    hasBubble = hasBubble,
                    hasLight = hasLight
                )
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenTool(item.toolId)
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.TextSecondary,
                        iconColor = item.accent
                    ),
                    icon = {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = subtitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = item.toolId.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (a11ySupported && a11yConnected) {
                item(key = "a11y_lock_screen") {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (!ToolkitAccessibilityService.performLockScreen()) {
                                Toast.makeText(context, "Lock screen not supported", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary,
                            secondaryContentColor = ToolkitPalette.TextSecondary,
                            iconColor = ToolkitPalette.CounterAccent
                        ),
                        icon = {
                            Icon(
                                imageVector = ToolkitIcons.LockScreen,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        secondaryLabel = {
                            Text(text = "Global action", maxLines = 1)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = "Lock Screen", maxLines = 1)
                    }
                }

                item(key = "a11y_screenshot") {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (!ToolkitAccessibilityService.performTakeScreenshot()) {
                                Toast.makeText(context, "Screenshot not supported", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary,
                            secondaryContentColor = ToolkitPalette.TextSecondary,
                            iconColor = ToolkitPalette.CounterAccent
                        ),
                        icon = {
                            Icon(
                                imageVector = ToolkitIcons.Screenshot,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        secondaryLabel = {
                            Text(text = "Global action", maxLines = 1)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = "Screenshot", maxLines = 1)
                    }
                }
            }

            if (ToolRegistry.isEnabled(ToolRegistry.ROUTE_GRAPHING_CALC)) {
                item(key = "header_graphing") {
                    ListHeader {
                        Text(
                            text = "Graphing",
                            color = ToolkitPalette.TextSecondary
                        )
                    }
                }

                item(key = "graphing_calc_entry") {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenGraphingCalc()
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary,
                            secondaryContentColor = ToolkitPalette.TextSecondary,
                            iconColor = ToolkitPalette.CompassAccent
                        ),
                        icon = {
                            Icon(
                                imageVector = ToolkitIcons.GraphingCalc,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        secondaryLabel = {
                            Text(text = "Offline plots, analysis & sliders", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = "Graphing Calc", maxLines = 1)
                    }
                }
            }

            item(key = "header_physics_lab") {
                ListHeader {
                    Text(
                        text = "Physics Lab",
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            items(
                items = labCategoryCounts,
                key = { (cat, _) -> "lab_cat_${cat.id}" }
            ) { (category, count) ->
                val catAccent = LabCatalog.categoryAccent(category)
                val catIcon = LabCatalog.categoryIcon(category)
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenLabCategory(category)
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.TextSecondary,
                        iconColor = catAccent
                    ),
                    icon = {
                        Icon(
                            imageVector = catIcon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = "$count experiments | ${category.summary}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = category.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            item(key = "lab_saved_csvs") {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenSavedCsvs()
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.TextSecondary,
                        iconColor = ToolkitPalette.CounterAccent
                    ),
                    icon = {
                        Icon(
                            imageVector = ToolkitIcons.CsvExport,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    secondaryLabel = {
                        Text(text = "Watch exports for adb pull", maxLines = 1)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "Saved CSVs", maxLines = 1)
                }
            }

            item(key = "home_diagnostics_row") {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (ToolRegistry.isEnabled(ToolRegistry.ROUTE_SELF_TEST)) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenSelfTest()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Self-Test", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                    if (ToolRegistry.isEnabled(ToolRegistry.ROUTE_DIAGNOSTICS)) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenDiagnostics()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Diagnostics", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }

            item(key = "settings_btn") {
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenSettings()
                    },
                    icon = {
                        Icon(
                            imageVector = ToolkitIcons.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Settings",
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteQuickButton(
    title: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                role = Role.Button,
                onClickLabel = "Open $title",
                onClick = onClick
            )
            .padding(vertical = 4.dp)
            .semantics { contentDescription = "Favourite $title" },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(ToolkitPalette.SurfaceHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = ToolkitPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

private fun toolSubtitle(
    toolId: ToolId,
    snapshots: TileSnapshots,
    hearingSettings: HearingHealthSettings,
    hearingSnapshot: HearingReportSnapshot,
    pauseReason: NoiseGuardPauseReason?,
    hasCompass: Boolean,
    hasBubble: Boolean,
    hasLight: Boolean
): String = when (toolId) {
    ToolId.COMPASS -> when {
        !hasCompass -> "No sensor"
        snapshots.lastCompassDeg != null && snapshots.lastCompassCardinal != null ->
            "Last ${snapshots.lastCompassDeg.roundToInt()}° ${snapshots.lastCompassCardinal}"
        else -> "Heading & north"
    }
    ToolId.BUBBLE -> when {
        !hasBubble -> "No sensor"
        snapshots.lastBubblePitchDeg != null && snapshots.lastBubbleRollDeg != null ->
            String.format(
                Locale.US,
                "P %+.1f° R %+.1f°",
                snapshots.lastBubblePitchDeg,
                snapshots.lastBubbleRollDeg
            )
        else -> "Pitch & roll level"
    }
    ToolId.LUX -> when {
        !hasLight -> "No sensor"
        snapshots.lastLux != null && snapshots.lastLuxLabel != null ->
            "${LuxClassifier.formatLux(snapshots.lastLux)} lx (${snapshots.lastLuxLabel})"
        else -> "Light meter"
    }
    ToolId.SOUND -> snapshots.lastSoundDba?.let {
        val approx = if (hearingSettings.hasUserCalibrated) "" else " approx"
        "${it.roundToInt()} dBA$approx (${snapshots.lastSoundZone ?: ""})".trim()
    } ?: "48 kHz A-weighted"
    ToolId.HEARING -> {
        val dose = hearingSnapshot.today.dosePercent.roundToInt()
        when {
            !hearingSettings.soundMonitoringEnabled -> "Est. dose $dose% · Guard off"
            pauseReason != null -> "Paused: ${pauseReason.label}"
            else -> "Est. dose $dose% · Active"
        }
    }
    ToolId.DICE -> snapshots.diceValue?.let { "Last roll: $it" } ?: "Fair d6"
    ToolId.COIN -> snapshots.coinSide?.let { "Last flip: ${it.label}" } ?: "Heads or tails"
    ToolId.COUNTER -> "Count: ${snapshots.counterValue}"
    ToolId.SOS -> "Morse flash beacon"
}
