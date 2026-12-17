package com.watchtoolkit.app.ui.lab

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.data.BubbleCalibration
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.ToolkitSettings
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.lab.LabExperimentSession
import com.watchtoolkit.app.core.lab.LabPermissionKind
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val INACTIVITY_AUTO_STOP_MS = 10 * 60_000L

@Composable
fun LabExperimentScreen(
    experimentId: ExperimentId,
    sensorRepository: ToolkitSensorRepository
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current

    val meta = remember(experimentId) { LabCatalog.metadata(experimentId) }
    val categoryAccent = remember(experimentId) { LabCatalog.categoryAccent(experimentId.category) }
    val accent = if (ambientState.isAmbient) Color.White else categoryAccent

    val settings by app.preferences.settingsFlow.collectAsStateWithLifecycle(initialValue = ToolkitSettings())
    val hearingSettings by app.preferences.hearingSettingsFlow.collectAsStateWithLifecycle(
        initialValue = HearingHealthSettings()
    )
    val inclinationCal by app.preferences.inclinationCalibrationFlow.collectAsStateWithLifecycle(
        initialValue = BubbleCalibration()
    )
    val hintSeenPref by app.preferences.labHintSeenFlow(experimentId).collectAsStateWithLifecycle(
        initialValue = true
    )

    val hardwareSupported = remember(experimentId, sensorRepository) {
        sensorRepository.isExperimentSupported(experimentId)
    }

    var permRefresh by remember { mutableIntStateOf(0) }
    val hasRequiredPermission = remember(permRefresh, experimentId) {
        when {
            experimentId.requiresMic -> ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            experimentId.requiresFineLocation -> ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            else -> true
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permRefresh++
    }

    val session = remember(experimentId) {
        LabExperimentSession(
            experimentId = experimentId,
            app = app,
            sensorRepository = sensorRepository
        )
    }

    var snapshot by remember(experimentId) { mutableStateOf(session.initialSnapshot()) }
    var isRunning by rememberSaveable(experimentId.routeId) { mutableStateOf(meta.autoStartOnOpen) }
    var isResumed by remember { mutableStateOf(false) }
    var showHintManual by rememberSaveable(experimentId.routeId) { mutableStateOf(false) }
    var lastInteractionMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var autoStopNotice by remember { mutableStateOf(false) }
    var savedBanner by remember { mutableStateOf<String?>(null) }

    // Parameter UI state synced into session
    var pendulumLengthM by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(1.00f) }
    var rollRadiusCm by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(5.0f) }
    var magnetSpacingCm by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(5.0f) }
    var acousticThreshDbfs by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(-22f) }
    var motionThreshMps2 by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(4.0f) }
    var opticalThreshLux by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(100f) }
    var opticalRising by rememberSaveable(experimentId.routeId) { mutableStateOf(true) }
    var collisionThreshNorm by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(0.14f) }
    var toneFreqHz by rememberSaveable(experimentId.routeId) { mutableFloatStateOf(440f) }
    var toneVolPct by rememberSaveable(experimentId.routeId) { mutableIntStateOf(35) }

    session.pendulumLengthM = pendulumLengthM
    session.rollRadiusCm = rollRadiusCm
    session.magnetSpacingCm = magnetSpacingCm
    session.acousticThresholdDbfs = acousticThreshDbfs
    session.motionThresholdMps2 = motionThreshMps2
    session.opticalThresholdLux = opticalThreshLux
    session.opticalTriggerRising = opticalRising
    session.collisionThresholdNorm = collisionThreshNorm
    session.toneFreqHz = toneFreqHz
    session.toneVolumePct = toneVolPct

    fun recordUserTouch() {
        lastInteractionMs = SystemClock.elapsedRealtime()
        autoStopNotice = false
    }

    KeepScreenOnEffect(enabled = settings.keepScreenOn && isRunning && !ambientState.isAmbient)

    // Lifecycle & Noise Guard coordination for all 8 microphone experiments.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isResumed = true
        recordUserTouch()
        if (experimentId.requiresMic &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            session.keepMicScreenLockWhileOpen = true
            app.captureCoordinator.setLiveScreenOpen(true)
            NoiseGuardService.startLiveMeterForeground(
                context = context,
                title = experimentId.title,
                detail = "Physics Lab 48 kHz"
            )
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        isResumed = false
        if (experimentId.requiresMic) {
            session.keepMicScreenLockWhileOpen = false
            app.captureCoordinator.setLiveScreenOpen(false)
            NoiseGuardService.stopLiveMeterForeground(context)
        }
    }

    DisposableEffect(experimentId) {
        onDispose {
            if (experimentId.requiresMic) {
                session.keepMicScreenLockWhileOpen = false
                app.captureCoordinator.setLiveScreenOpen(false)
                NoiseGuardService.stopLiveMeterForeground(context)
            }
        }
    }

    // 10-minute inactivity auto-stop while running.
    LaunchedEffect(isRunning, isResumed, lastInteractionMs) {
        if (!isRunning || !isResumed) return@LaunchedEffect
        val elapsed = SystemClock.elapsedRealtime() - lastInteractionMs
        val remaining = (INACTIVITY_AUTO_STOP_MS - elapsed).coerceAtLeast(0L)
        delay(remaining)
        isRunning = false
        autoStopNotice = true
    }

    // Active experiment execution (unregisters sensor / mic / AudioTrack immediately on pause or exit).
    val showingHint = !hintSeenPref || showHintManual
    LaunchedEffect(hardwareSupported, hasRequiredPermission, isResumed, isRunning, showingHint) {
        if (!hardwareSupported || !hasRequiredPermission || !isResumed || !isRunning || showingHint) {
            return@LaunchedEffect
        }
        if (experimentId.requiresMic) {
            session.keepMicScreenLockWhileOpen = true
            app.captureCoordinator.setLiveScreenOpen(true)
            NoiseGuardService.startLiveMeterForeground(
                context = context,
                title = experimentId.title,
                detail = "Physics Lab 48 kHz"
            )
        }
        try {
            session.runActiveLoop(
                settingsProvider = { settings },
                calibrationDbProvider = { hearingSettings.calibrationOffsetDb },
                inclinationZeroProvider = { inclinationCal.zeroPitchDeg to inclinationCal.zeroRollDeg },
                isAmbient = { ambientState.isAmbient },
                isStillActive = { isRunning && isResumed && !showingHint },
                onSnapshot = { next ->
                    snapshot = next
                    if (next.timerCompleted) {
                        isRunning = false
                    }
                }
            )
        } finally {
            if (experimentId.requiresMic && !isResumed) {
                session.keepMicScreenLockWhileOpen = false
                app.captureCoordinator.setLiveScreenOpen(false)
                NoiseGuardService.stopLiveMeterForeground(context)
            }
        }
    }

    val scrollState = rememberScrollState()
    val hintScroll = rememberScrollState()

    ScreenScaffold(scrollState = if (showingHint) hintScroll else scrollState) { _ ->
        when {
            !hardwareSupported || snapshot.isMissingSensor -> {
                ToolEmptyOrErrorScreen(
                    title = experimentId.title,
                    message = "No sensor available on this watch.",
                    accentColor = accent
                )
            }

            !hasRequiredPermission || snapshot.permissionNeeded != null -> {
                val isMic = experimentId.requiresMic || snapshot.permissionNeeded == LabPermissionKind.MICROPHONE
                ToolEmptyOrErrorScreen(
                    title = if (isMic) "Microphone needed" else "GPS permission needed",
                    message = if (isMic) {
                        "Audio stays on your watch and pauses Noise Guard while this experiment is open."
                    } else {
                        "Location (GPS) ignores fixes worse than 20 m accuracy and processes data only on your watch."
                    },
                    accentColor = accent,
                    actionLabel = if (isMic) "Allow microphone" else "Allow GPS",
                    onAction = {
                        val perms = if (isMic) {
                            buildList {
                                add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }.toTypedArray()
                        } else {
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                        permissionLauncher.launch(perms)
                    }
                )
            }

            showingHint -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ToolkitPalette.OledBlack)
                        .watchRotaryVerticalScroll(hintScroll)
                        .padding(horizontal = roundSafeHorizontalPadding(), vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = experimentId.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = accent,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "How to use",
                        style = MaterialTheme.typography.labelMedium,
                        color = ToolkitPalette.TextPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = meta.howToUse,
                        style = MaterialTheme.typography.bodySmall,
                        color = ToolkitPalette.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                    if (!meta.staticAccuracyNote.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = meta.staticAccuracyNote,
                            style = MaterialTheme.typography.bodyExtraSmall,
                            color = ToolkitPalette.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            recordUserTouch()
                            showHintManual = false
                            scope.launch { app.preferences.setLabHintSeen(experimentId, true) }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = ToolkitPalette.OledBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Got it", maxLines = 1)
                    }
                }
            }

            else -> {
                val statusText = when {
                    ambientState.isAmbient -> "Ambient"
                    autoStopNotice -> "Auto-paused 10m"
                    !isRunning -> "Paused"
                    else -> snapshot.statusBadge
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ToolkitPalette.OledBlack)
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                recordUserTouch()
                                tryAwaitRelease()
                            })
                        }
                        .watchRotaryVerticalScroll(scrollState)
                        .padding(horizontal = roundSafeHorizontalPadding(), vertical = 22.dp)
                        .semantics {
                            contentDescription = "${experimentId.title}, ${snapshot.primaryText}, $statusText"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = experimentId.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (autoStopNotice) ToolkitPalette.Warning else ToolkitPalette.TextSecondary,
                        maxLines = 1
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = snapshot.primaryText,
                        style = MaterialTheme.typography.titleLarge.tabular(),
                        color = ToolkitPalette.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (snapshot.secondaryText.isNotEmpty()) {
                        Text(
                            text = snapshot.secondaryText,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = ToolkitPalette.TextSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                    }

                    if (snapshot.tertiaryText.isNotEmpty()) {
                        Text(
                            text = snapshot.tertiaryText,
                            style = MaterialTheme.typography.bodyExtraSmall.tabular(),
                            color = ToolkitPalette.TextSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    LabGraphCanvas(
                        data = snapshot.graphData,
                        accent = accent,
                        isAmbient = ambientState.isAmbient,
                        modifier = Modifier.fillMaxWidth(0.95f)
                    )

                    val rateLine = if (snapshot.measuredRateHz > 0f) {
                        String.format(Locale.US, "Rate %.1f Hz", snapshot.measuredRateHz)
                    } else {
                        "Rate --"
                    }
                    val infoLine = if (snapshot.accuracyDetail.isNotBlank()) {
                        "$rateLine | ${snapshot.accuracyDetail}"
                    } else {
                        rateLine
                    }
                    Text(
                        text = infoLine,
                        style = MaterialTheme.typography.bodyExtraSmall.tabular(),
                        color = ToolkitPalette.TextSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 3
                    )

                    if (!ambientState.isAmbient) {
                        Spacer(modifier = Modifier.height(8.dp))

                        // Primary 3-control bar: Start/Pause, Clear, Save CSV
                        Row(
                            modifier = Modifier.fillMaxWidth(0.96f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    recordUserTouch()
                                    if (!isRunning) {
                                        session.armTimerIfNeeded()
                                    }
                                    isRunning = !isRunning
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isRunning) ToolkitPalette.SurfaceHigh else accent,
                                    contentColor = if (isRunning) ToolkitPalette.TextPrimary else ToolkitPalette.OledBlack
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = if (isRunning) "Pause" else "Start",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    recordUserTouch()
                                    session.clearAll()
                                    snapshot = session.initialSnapshot()
                                    savedBanner = null
                                    if (experimentId.category.name == "TIMERS" && isRunning) {
                                        session.armTimerIfNeeded()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }

                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    recordUserTouch()
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            session.saveCsv(context)
                                        }
                                        savedBanner = "Saved ${res.file.name} (${res.rowCount} rows)"
                                        Toast.makeText(
                                            context,
                                            "Saved ${res.file.name}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                enabled = snapshot.recordedRowCount > 0,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = ToolkitPalette.Surface,
                                    contentColor = ToolkitPalette.TextPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "CSV",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }

                        if (savedBanner != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "$savedBanner (adb pull from exports/)",
                                style = MaterialTheme.typography.bodyExtraSmall,
                                color = accent,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Experiment-specific controls (only when applicable)
                        ExperimentParameterControls(
                            experimentId = experimentId,
                            accent = accent,
                            isCalibrated = inclinationCal.isCalibrated,
                            pendulumLengthM = pendulumLengthM,
                            onPendulumLengthChange = {
                                recordUserTouch()
                                pendulumLengthM = it
                            },
                            rollRadiusCm = rollRadiusCm,
                            onRollRadiusChange = {
                                recordUserTouch()
                                rollRadiusCm = it
                            },
                            magnetSpacingCm = magnetSpacingCm,
                            onMagnetSpacingChange = {
                                recordUserTouch()
                                magnetSpacingCm = it
                            },
                            acousticThreshDbfs = acousticThreshDbfs,
                            onAcousticThreshChange = {
                                recordUserTouch()
                                acousticThreshDbfs = it
                            },
                            motionThreshMps2 = motionThreshMps2,
                            onMotionThreshChange = {
                                recordUserTouch()
                                motionThreshMps2 = it
                            },
                            opticalThreshLux = opticalThreshLux,
                            onOpticalThreshChange = {
                                recordUserTouch()
                                opticalThreshLux = it
                            },
                            opticalRising = opticalRising,
                            onToggleOpticalEdge = {
                                recordUserTouch()
                                opticalRising = !opticalRising
                            },
                            collisionThreshNorm = collisionThreshNorm,
                            onCollisionThreshChange = {
                                recordUserTouch()
                                collisionThreshNorm = it
                            },
                            toneFreqHz = toneFreqHz,
                            onToneFreqChange = {
                                recordUserTouch()
                                toneFreqHz = it
                            },
                            toneVolPct = toneVolPct,
                            onToneVolChange = {
                                recordUserTouch()
                                toneVolPct = it
                            },
                            onSetPressureRef = {
                                recordUserTouch()
                                session.setPressureReference()
                            },
                            onCalibrateInclination = {
                                recordUserTouch()
                                val (rp, rr) = session.latestRawInclination()
                                scope.launch { app.preferences.saveInclinationCalibration(rp, rr) }
                            },
                            onResetInclinationCal = {
                                recordUserTouch()
                                scope.launch { app.preferences.clearInclinationCalibration() }
                            }
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                recordUserTouch()
                                showHintManual = true
                            },
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(text = "How to use", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExperimentParameterControls(
    experimentId: ExperimentId,
    accent: Color,
    isCalibrated: Boolean,
    pendulumLengthM: Float,
    onPendulumLengthChange: (Float) -> Unit,
    rollRadiusCm: Float,
    onRollRadiusChange: (Float) -> Unit,
    magnetSpacingCm: Float,
    onMagnetSpacingChange: (Float) -> Unit,
    acousticThreshDbfs: Float,
    onAcousticThreshChange: (Float) -> Unit,
    motionThreshMps2: Float,
    onMotionThreshChange: (Float) -> Unit,
    opticalThreshLux: Float,
    onOpticalThreshChange: (Float) -> Unit,
    opticalRising: Boolean,
    onToggleOpticalEdge: () -> Unit,
    collisionThreshNorm: Float,
    onCollisionThreshChange: (Float) -> Unit,
    toneFreqHz: Float,
    onToneFreqChange: (Float) -> Unit,
    toneVolPct: Int,
    onToneVolChange: (Int) -> Unit,
    onSetPressureRef: () -> Unit,
    onCalibrateInclination: () -> Unit,
    onResetInclinationCal: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    when (experimentId) {
        ExperimentId.PENDULUM -> {
            StepperCard(
                label = "String length L",
                valueText = String.format(Locale.US, "%.2f m", pendulumLengthM),
                onDec = { onPendulumLengthChange((pendulumLengthM - 0.05f).coerceIn(0.10f, 5.00f)) },
                onInc = { onPendulumLengthChange((pendulumLengthM + 0.05f).coerceIn(0.10f, 5.00f)) }
            )
        }

        ExperimentId.ROLL -> {
            StepperCard(
                label = "Wheel radius r",
                valueText = String.format(Locale.US, "%.1f cm", rollRadiusCm),
                onDec = { onRollRadiusChange((rollRadiusCm - 0.5f).coerceIn(1.0f, 100.0f)) },
                onInc = { onRollRadiusChange((rollRadiusCm + 0.5f).coerceIn(1.0f, 100.0f)) }
            )
        }

        ExperimentId.MAGNETIC_RULER -> {
            StepperCard(
                label = "Magnet spacing",
                valueText = String.format(Locale.US, "%.1f cm", magnetSpacingCm),
                onDec = { onMagnetSpacingChange((magnetSpacingCm - 0.5f).coerceIn(1.0f, 50.0f)) },
                onInc = { onMagnetSpacingChange((magnetSpacingCm + 0.5f).coerceIn(1.0f, 50.0f)) }
            )
        }

        ExperimentId.PRESSURE,
        ExperimentId.ELEVATOR -> {
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSetPressureRef()
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = ToolkitPalette.Surface,
                    contentColor = ToolkitPalette.TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text(text = "Set reference (0 m)", maxLines = 1)
            }
        }

        ExperimentId.INCLINATION -> {
            Row(
                modifier = Modifier.fillMaxWidth(0.94f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onCalibrateInclination()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(text = "Calibrate flat", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                if (isCalibrated) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onResetInclinationCal()
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Reset", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }

        ExperimentId.STOPWATCH_ACOUSTIC -> {
            StepperCard(
                label = "Sound trigger",
                valueText = String.format(Locale.US, "%.0f dBFS", acousticThreshDbfs),
                onDec = { onAcousticThreshChange((acousticThreshDbfs - 3f).coerceIn(-55f, -3f)) },
                onInc = { onAcousticThreshChange((acousticThreshDbfs + 3f).coerceIn(-55f, -3f)) }
            )
        }

        ExperimentId.STOPWATCH_MOTION -> {
            StepperCard(
                label = "Accel trigger",
                valueText = String.format(Locale.US, "%.1f m/s^2", motionThreshMps2),
                onDec = { onMotionThreshChange((motionThreshMps2 - 0.5f).coerceIn(0.5f, 30f)) },
                onInc = { onMotionThreshChange((motionThreshMps2 + 0.5f).coerceIn(0.5f, 30f)) }
            )
        }

        ExperimentId.STOPWATCH_OPTICAL -> {
            Column(
                modifier = Modifier.fillMaxWidth(0.94f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StepperCard(
                    label = "Lux threshold",
                    valueText = String.format(Locale.US, "%.0f lx", opticalThreshLux),
                    onDec = { onOpticalThreshChange((opticalThreshLux * 0.7f).coerceAtLeast(5f)) },
                    onInc = { onOpticalThreshChange((opticalThreshLux * 1.4f).coerceAtMost(20_000f)) }
                )
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleOpticalEdge()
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
                        text = if (opticalRising) "Trigger: Dark to Bright" else "Trigger: Bright to Dark",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1
                    )
                }
            }
        }

        ExperimentId.COLLISION -> {
            StepperCard(
                label = "Impact threshold",
                valueText = String.format(Locale.US, "%.2f FS", collisionThreshNorm),
                onDec = { onCollisionThreshChange((collisionThreshNorm - 0.02f).coerceIn(0.04f, 0.80f)) },
                onInc = { onCollisionThreshChange((collisionThreshNorm + 0.02f).coerceIn(0.04f, 0.80f)) }
            )
        }

        ExperimentId.TONE_GENERATOR -> {
            Column(
                modifier = Modifier.fillMaxWidth(0.94f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                StepperCard(
                    label = "Frequency (20 to 20k)",
                    valueText = String.format(Locale.US, "%.0f Hz", toneFreqHz),
                    onDec = {
                        val step = when {
                            toneFreqHz <= 100f -> 10f
                            toneFreqHz <= 1000f -> 20f
                            toneFreqHz <= 5000f -> 200f
                            else -> 500f
                        }
                        onToneFreqChange((toneFreqHz - step).coerceIn(20f, 20_000f))
                    },
                    onInc = {
                        val step = when {
                            toneFreqHz < 100f -> 10f
                            toneFreqHz < 1000f -> 20f
                            toneFreqHz < 5000f -> 200f
                            else -> 500f
                        }
                        onToneFreqChange((toneFreqHz + step).coerceIn(20f, 20_000f))
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (preset in listOf(100f, 440f, 1000f, 4000f)) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToneFreqChange(preset)
                            },
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = if (preset >= 1000f) "${(preset / 1000).toInt()}k" else "${preset.toInt()}",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                maxLines = 1
                            )
                        }
                    }
                }
                StepperCard(
                    label = "Output level",
                    valueText = "$toneVolPct%",
                    onDec = { onToneVolChange((toneVolPct - 5).coerceIn(5, 80)) },
                    onInc = { onToneVolChange((toneVolPct + 5).coerceIn(5, 80)) }
                )
                Text(
                    text = "Volume safety warning: keep speaker away from your ear at high levels. Watch speaker output is weak at low frequencies.",
                    style = MaterialTheme.typography.bodyExtraSmall,
                    color = ToolkitPalette.Warning,
                    textAlign = TextAlign.Center
                )
            }
        }

        else -> Unit
    }
}

@Composable
private fun StepperCard(
    label: String,
    valueText: String,
    onDec: () -> Unit,
    onInc: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth(0.95f)
            .clip(MaterialTheme.shapes.large)
            .background(ToolkitPalette.Surface)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onDec()
            },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        ) {
            Text(text = "-", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.titleSmall.tabular(),
                color = ToolkitPalette.TextPrimary,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = ToolkitPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        OutlinedButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onInc()
            },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        ) {
            Text(text = "+", style = MaterialTheme.typography.titleMedium)
        }
    }
}
