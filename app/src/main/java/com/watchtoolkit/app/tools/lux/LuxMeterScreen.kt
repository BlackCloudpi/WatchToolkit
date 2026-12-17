package com.watchtoolkit.app.tools.lux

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.math.LuxClassifier
import com.watchtoolkit.app.core.sensor.SensorUiState
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.tiles.LuxMeterTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

@Composable
fun LuxMeterScreen(
    preferences: ToolkitPreferences,
    sensorRepository: ToolkitSensorRepository,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current

    var isHeld by rememberSaveable { mutableStateOf(false) }
    var heldLux by rememberSaveable { mutableStateOf<Float?>(null) }
    var heldLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var minLux by rememberSaveable { mutableStateOf<Float?>(null) }
    var maxLux by rememberSaveable { mutableStateOf<Float?>(null) }

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    val luxFlow = remember(sensorRepository) {
        sensorRepository.observeLux(isAmbient = { ambientState.isAmbient }).conflate()
    }
    val uiState by luxFlow.collectAsStateWithLifecycle(
        initialValue = SensorUiState.Waiting,
        minActiveState = Lifecycle.State.RESUMED
    )

    LaunchedEffect(uiState, isHeld) {
        val active = uiState as? SensorUiState.Active ?: return@LaunchedEffect
        val (lux, label) = active.data
        if (!isHeld) {
            heldLux = lux
            heldLabel = label
            minLux = minLux?.let { kotlin.math.min(it, lux) } ?: lux
            maxLux = maxLux?.let { kotlin.math.max(it, lux) } ?: lux
        }
    }

    val appScope = remember(context) { (context.applicationContext as WatchToolkitApp).appScope }
    DisposableEffect(Unit) {
        onDispose {
            val latest = heldLux
            val label = heldLabel
            if (latest != null && label != null) {
                appScope.launch {
                    preferences.saveLuxSnapshot(latest, label)
                    TileService.getUpdater(context).requestUpdate(LuxMeterTileService::class.java)
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.LuxAccent

    ScreenScaffold(scrollState = scrollState) { _ ->
        when (uiState) {
            SensorUiState.NoSensor -> {
                ToolEmptyOrErrorScreen(
                    title = "Lux Meter",
                    message = "No sensor",
                    accentColor = accent
                )
            }

            SensorUiState.Waiting -> {
                if (heldLux == null) {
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
                                text = "Reading light",
                                style = MaterialTheme.typography.bodySmall,
                                color = ToolkitPalette.TextSecondary
                            )
                        }
                    }
                }
            }

            is SensorUiState.Active -> Unit
        }

        val displayLux = heldLux
        val displayLabel = heldLabel
        if (uiState != SensorUiState.NoSensor && displayLux != null && displayLabel != null) {
            val luxFormatted = LuxClassifier.formatLux(displayLux)
            val minFormatted = minLux?.let { LuxClassifier.formatLux(it) } ?: "--"
            val maxFormatted = maxLux?.let { LuxClassifier.formatLux(it) } ?: "--"

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ToolkitPalette.OledBlack)
                    .watchRotaryVerticalScroll(scrollState)
                    .padding(horizontal = roundSafeHorizontalPadding(), vertical = 26.dp)
                    .semantics {
                        contentDescription = "Light level $luxFormatted lux, $displayLabel"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (isHeld) "$displayLabel (Held)" else displayLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = accent
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "$luxFormatted lx",
                    style = MaterialTheme.typography.displayMedium.tabular(),
                    color = ToolkitPalette.TextPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Min $minFormatted",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = ToolkitPalette.TextSecondary
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Max $maxFormatted",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = ToolkitPalette.TextSecondary
                    )
                }

                if (!ambientState.isAmbient) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(0.9f),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                isHeld = !isHeld
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isHeld) accent else ToolkitPalette.SurfaceHigh,
                                contentColor = if (isHeld) ToolkitPalette.OledBlack else ToolkitPalette.TextPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = if (isHeld) "Resume" else "Hold",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                minLux = displayLux
                                maxLux = displayLux
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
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
