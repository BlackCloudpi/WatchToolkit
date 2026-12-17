package com.watchtoolkit.app.tools.bubble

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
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
import com.watchtoolkit.app.core.data.BubbleCalibration
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.math.BubbleReading
import com.watchtoolkit.app.core.sensor.SensorUiState
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.tiles.BubbleLevelTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun BubbleLevelScreen(
    preferences: ToolkitPreferences,
    sensorRepository: ToolkitSensorRepository,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current

    val calibration by preferences.bubbleCalibrationFlow.collectAsStateWithLifecycle(
        initialValue = BubbleCalibration()
    )

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    val readingFlow = remember(sensorRepository) {
        sensorRepository.observeBubbleLevel(
            zeroPitchDegProvider = { calibration.zeroPitchDeg },
            zeroRollDegProvider = { calibration.zeroRollDeg },
            isAmbient = { ambientState.isAmbient }
        ).conflate()
    }
    val uiState by readingFlow.collectAsStateWithLifecycle(
        initialValue = SensorUiState.Waiting,
        minActiveState = Lifecycle.State.RESUMED
    )

    var lastReading by remember { mutableStateOf<BubbleReading?>(null) }
    var wasLevel by remember { mutableStateOf(false) }

    LaunchedEffect(uiState) {
        val active = uiState as? SensorUiState.Active ?: return@LaunchedEffect
        lastReading = active.data
        if (active.data.isLevel && !wasLevel && !ambientState.isAmbient) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        wasLevel = active.data.isLevel
    }

    val appScope = remember(context) { (context.applicationContext as WatchToolkitApp).appScope }
    DisposableEffect(Unit) {
        onDispose {
            val latest = lastReading
            if (latest != null) {
                appScope.launch {
                    preferences.saveBubbleSnapshot(latest.calibratedPitchDeg, latest.calibratedRollDeg)
                    TileService.getUpdater(context).requestUpdate(BubbleLevelTileService::class.java)
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.BubbleAccent

    ScreenScaffold(scrollState = scrollState) { _ ->
        when (val state = uiState) {
            SensorUiState.NoSensor -> {
                ToolEmptyOrErrorScreen(
                    title = "Bubble Level",
                    message = "No sensor",
                    accentColor = accent
                )
            }

            SensorUiState.Waiting -> {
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
                            text = "Reading gravity",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }
                }
            }

            is SensorUiState.Active -> {
                val reading = state.data
                val pitchText = String.format(Locale.US, "%+.1f°", reading.calibratedPitchDeg)
                val rollText = String.format(Locale.US, "%+.1f°", reading.calibratedRollDeg)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ToolkitPalette.OledBlack)
                        .semantics {
                            contentDescription = "Bubble level pitch $pitchText, roll $rollText"
                        }
                ) {
                    // Spirit level reticle drawn across the circular face.
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val maxRadius = (size.minDimension / 2f) - 16.dp.toPx()
                        val ringColor = if (reading.isLevel) accent else ToolkitPalette.Outline

                        drawCircle(
                            color = ringColor,
                            radius = maxRadius,
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                        drawCircle(
                            color = if (reading.isLevel) accent else ToolkitPalette.OutlineSubtle,
                            radius = 16.dp.toPx(),
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                        drawLine(
                            color = ToolkitPalette.OutlineSubtle,
                            start = Offset(center.x - maxRadius, center.y),
                            end = Offset(center.x + maxRadius, center.y),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = ToolkitPalette.OutlineSubtle,
                            start = Offset(center.x, center.y - maxRadius),
                            end = Offset(center.x, center.y + maxRadius),
                            strokeWidth = 1.dp.toPx()
                        )

                        val bubbleRadius = 11.dp.toPx()
                        val travel = maxRadius - bubbleRadius
                        val bubbleCenter = Offset(
                            x = center.x + reading.bubbleNormX * travel,
                            y = center.y + reading.bubbleNormY * travel
                        )
                        if (ambientState.isAmbient) {
                            drawCircle(
                                color = Color.White,
                                radius = bubbleRadius,
                                center = bubbleCenter,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        } else {
                            drawCircle(
                                color = accent.copy(alpha = if (reading.isLevel) 0.92f else 0.72f),
                                radius = bubbleRadius,
                                center = bubbleCenter
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .watchRotaryVerticalScroll(scrollState)
                            .padding(horizontal = roundSafeHorizontalPadding(), vertical = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (reading.isLevel) "Level" else "Bubble Level",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (reading.isLevel) accent else ToolkitPalette.TextSecondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "P $pitchText   R $rollText",
                                style = MaterialTheme.typography.titleMedium.tabular(),
                                color = ToolkitPalette.TextPrimary,
                                textAlign = TextAlign.Center
                            )
                            if (calibration.isCalibrated) {
                                Text(
                                    text = "Calibrated offset active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent
                                )
                            }
                        }

                        if (!ambientState.isAmbient) {
                            Row(
                                modifier = Modifier.fillMaxWidth(0.92f),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch {
                                            preferences.saveBubbleCalibration(
                                                reading.rawPitchDeg,
                                                reading.rawRollDeg
                                            )
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = ToolkitPalette.OledBlack
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text(
                                        text = "Calibrate flat",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (calibration.isCalibrated) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch { preferences.clearBubbleCalibration() }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text(
                                            text = "Reset",
                                            style = MaterialTheme.typography.labelMedium,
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
    }
}
