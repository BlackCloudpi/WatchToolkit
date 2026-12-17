package com.watchtoolkit.app.tools.sound

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.audio.HearingAlertEvaluator
import com.watchtoolkit.app.core.audio.HearingDoseMath
import com.watchtoolkit.app.core.audio.LiveSoundSample
import com.watchtoolkit.app.core.audio.SoundHistoryRingBuffer
import com.watchtoolkit.app.core.audio.SoundZone
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.service.NoiseGuardNotifier
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import com.watchtoolkit.app.tiles.SoundMeterTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import kotlin.math.roundToInt

@Composable
fun SoundMeterScreen(
    keepScreenOn: Boolean,
    onOpenHearingReport: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val ambientState = LocalAmbientState.current

    val hearingSettings by app.preferences.hearingSettingsFlow.collectAsStateWithLifecycle(
        initialValue = HearingHealthSettings()
    )

    var permRefresh by remember { mutableIntStateOf(0) }
    val hasMicPermission = remember(permRefresh) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permRefresh++
    }

    var isSlowWeighting by rememberSaveable { mutableStateOf(false) }
    var resetToken by remember { mutableLongStateOf(0L) }
    var liveSample by remember { mutableStateOf<LiveSoundSample?>(null) }
    var micUnavailable by remember { mutableStateOf(false) }
    var isResumed by remember { mutableStateOf(false) }

    val historyBuffer = remember { SoundHistoryRingBuffer(capacity = 60) }
    val graphSnapshot = remember { FloatArray(60) }
    var graphCount by remember { mutableIntStateOf(0) }
    var lastGraphRedrawMs by remember { mutableLongStateOf(0L) }

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isResumed = true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            NoiseGuardService.startLiveMeterForeground(context)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        isResumed = false
        app.captureCoordinator.setLiveScreenOpen(false)
        NoiseGuardService.stopLiveMeterForeground(context)
    }

    LaunchedEffect(hasMicPermission, isResumed) {
        if (!hasMicPermission || !isResumed) return@LaunchedEffect
        micUnavailable = false

        val ok = withContext(Dispatchers.Default) {
            app.captureCoordinator.streamLive48kHz(
                isSlowMode = { isSlowWeighting },
                calibrationOffsetDbProvider = { hearingSettings.calibrationOffsetDb },
                resetSignal = { resetToken },
                onSecondCompleted = { secLeqDbA, secPeakDbA ->
                    historyBuffer.add(secLeqDbA)
                    val latestSettings = app.preferences.getHearingSettings()
                    val nowHour = LocalTime.now().hour
                    val doseDelta = HearingDoseMath.doseDeltaPercent(secLeqDbA.toDouble(), 1.0)
                    val mutation = app.hearingStore.recordMeasuredInterval(
                        leqDbA = secLeqDbA,
                        peakSampleDbA = secPeakDbA,
                        durationSeconds = 1L,
                        doseDeltaPercent = doseDelta,
                        thresholdDb = latestSettings.loudThresholdDb,
                        hourOfDay = nowHour,
                        dailyLimitAlertsEnabled = latestSettings.dailyLimitAlertsEnabled
                    )

                    val nowEpochMs = System.currentTimeMillis()
                    val loudDecision = HearingAlertEvaluator.evaluateLoudAlert(
                        settings = latestSettings,
                        currentOrPeakDbA = secPeakDbA,
                        leq30sDbA = liveSample?.leq30sDbA,
                        lastAlertEpochMs = mutation.today.lastLoudAlertEpochMs,
                        nowEpochMs = nowEpochMs,
                        hourOfDay = nowHour
                    )
                    if (loudDecision.shouldFire) {
                        app.hearingStore.recordLoudAlertFired(nowEpochMs)
                        NoiseGuardNotifier.postLoudEnvironmentAlert(context, loudDecision.message)
                        withContext(Dispatchers.Main) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }

                    val inQuiet = latestSettings.quietHoursEnabled &&
                        HearingAlertEvaluator.isWithinQuietHours(
                            nowHour,
                            latestSettings.quietStartHour,
                            latestSettings.quietEndHour
                        )
                    val snoozed = HearingAlertEvaluator.isSnoozed(latestSettings.snoozeUntilEpochMs, nowEpochMs)
                    if (!inQuiet && !snoozed) {
                        if (mutation.triggerDose100) {
                            NoiseGuardNotifier.postDoseLimitAlert(context, 100, mutation.today.dosePercent)
                        } else if (mutation.triggerDose80) {
                            NoiseGuardNotifier.postDoseLimitAlert(context, 80, mutation.today.dosePercent)
                        }
                    }
                },
                onSample = { sample ->
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val minDrawInterval = if (ambientState.isAmbient) 1_000L else 33L
                    if (nowElapsed - lastGraphRedrawMs >= minDrawInterval) {
                        lastGraphRedrawMs = nowElapsed
                        liveSample = sample
                        graphCount = historyBuffer.copyInto(graphSnapshot)
                    }
                }
            )
        }
        if (!ok && isResumed) {
            micUnavailable = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            app.captureCoordinator.setLiveScreenOpen(false)
            NoiseGuardService.stopLiveMeterForeground(context)
            val latest = liveSample
            if (latest != null) {
                app.appScope.launch {
                    app.preferences.saveSoundSnapshot(latest.weightedDbA, latest.zone.label)
                    TileService.getUpdater(context).requestUpdate(SoundMeterTileService::class.java)
                    TileService.getUpdater(context).requestUpdate(NoiseGuardTileService::class.java)
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.SoundAccent

    ScreenScaffold(scrollState = scrollState) { _ ->
        when {
            !hasMicPermission -> {
                ToolEmptyOrErrorScreen(
                    title = "Microphone needed",
                    message = "Watch Toolkit measures sound on your watch only and never records or uploads audio.",
                    accentColor = accent,
                    actionLabel = "Allow microphone",
                    onAction = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        permLauncher.launch(perms)
                    }
                )
            }

            micUnavailable -> {
                ToolEmptyOrErrorScreen(
                    title = "Sound Meter",
                    message = "No microphone available",
                    accentColor = accent
                )
            }

            liveSample == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ToolkitPalette.OledBlack),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Listening (48 kHz)",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }
                }
            }

            else -> {
                val sample = liveSample ?: return@ScreenScaffold
                val zoneColor = if (ambientState.isAmbient) {
                    Color.White
                } else {
                    zoneAccent(sample.zone)
                }
                val approxTag = if (hearingSettings.hasUserCalibrated) "" else "Approximate"
                val dbText = "${sample.weightedDbA.roundToInt()}"

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ToolkitPalette.OledBlack)
                        .watchRotaryVerticalScroll(scrollState)
                        .padding(horizontal = roundSafeHorizontalPadding(), vertical = 22.dp)
                        .semantics {
                            contentDescription = "$dbText dBA ${sample.zone.label}"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = dbText,
                            style = MaterialTheme.typography.displayMedium.tabular(),
                            color = zoneColor,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "dBA",
                            style = MaterialTheme.typography.labelMedium,
                            color = ToolkitPalette.TextSecondary,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }

                    Text(
                        text = if (approxTag.isNotEmpty()) "${sample.zone.label} · $approxTag" else sample.zone.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = zoneColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    SoundHistoryGraph(
                        samples = graphSnapshot,
                        count = graphCount,
                        lineColor = zoneColor,
                        isAmbient = ambientState.isAmbient,
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(40.dp)
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "Min ${sample.minDbA.roundToInt()}  Avg ${sample.avgDbA.roundToInt()}  Max ${sample.maxDbA.roundToInt()}",
                        style = MaterialTheme.typography.bodyExtraSmall.tabular(),
                        color = ToolkitPalette.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Peak ${sample.peakHoldDbA.roundToInt()}  Leq ${sample.sessionLeqDbA.roundToInt()}",
                        style = MaterialTheme.typography.bodyExtraSmall.tabular(),
                        color = ToolkitPalette.TextSecondary,
                        textAlign = TextAlign.Center
                    )

                    if (!ambientState.isAmbient) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(0.94f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isSlowWeighting = !isSlowWeighting
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = ToolkitPalette.SurfaceHigh,
                                    contentColor = ToolkitPalette.TextPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = if (isSlowWeighting) "Slow" else "Fast",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    resetToken++
                                    historyBuffer.clear()
                                    graphCount = 0
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "Reset",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }

                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onOpenHearingReport()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = ToolkitPalette.OledBlack
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "Report",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundHistoryGraph(
    samples: FloatArray,
    count: Int,
    lineColor: Color,
    isAmbient: Boolean,
    modifier: Modifier = Modifier
) {
    val path = remember { Path() }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val gridColor = if (isAmbient) Color(0xFF444444) else ToolkitPalette.OutlineSubtle
        drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1.dp.toPx())
        if (count < 2) return@Canvas

        path.reset()
        val minDb = 30f
        val maxDb = 110f
        val stepX = w / (samples.size - 1).coerceAtLeast(1)
        val xStartOffset = w - (count - 1) * stepX
        for (i in 0 until count) {
            val clamped = ((samples[i] - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
            val x = xStartOffset + i * stepX
            val y = h - clamped * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private fun zoneAccent(zone: SoundZone): Color = when (zone) {
    SoundZone.QUIET -> ToolkitPalette.ZoneQuiet
    SoundZone.MODERATE -> ToolkitPalette.ZoneModerate
    SoundZone.LOUD -> ToolkitPalette.ZoneLoud
    SoundZone.HARMFUL -> ToolkitPalette.ZoneHarmful
}
