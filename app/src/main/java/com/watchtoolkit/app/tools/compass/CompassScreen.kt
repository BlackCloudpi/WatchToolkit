package com.watchtoolkit.app.tools.compass

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.math.CompassMath
import com.watchtoolkit.app.core.sensor.CompassReading
import com.watchtoolkit.app.core.sensor.CompassSource
import com.watchtoolkit.app.core.sensor.SensorUiState
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.tiles.CompassTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun CompassScreen(
    preferences: ToolkitPreferences,
    sensorRepository: ToolkitSensorRepository,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current
    val settings by preferences.settingsFlow.collectAsStateWithLifecycle(
        initialValue = com.watchtoolkit.app.core.data.ToolkitSettings()
    )

    var permissionDeniedNote by rememberSaveable { mutableStateOf(false) }
    var permissionRefreshKey by remember { mutableIntStateOf(0) }

    val hasLocationPermission = remember(permissionRefreshKey, settings.trueNorthEnabled) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    val effectiveTrueNorth = settings.trueNorthEnabled && hasLocationPermission

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        permissionRefreshKey++
        scope.launch {
            if (granted) {
                permissionDeniedNote = false
                preferences.setTrueNorthEnabled(true)
            } else {
                permissionDeniedNote = true
                preferences.setTrueNorthEnabled(false)
            }
        }
    }

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    val compassFlow = remember(effectiveTrueNorth, permissionRefreshKey) {
        sensorRepository.observeCompass(
            useTrueNorth = effectiveTrueNorth,
            isAmbient = { ambientState.isAmbient }
        ).conflate()
    }
    val uiState by compassFlow.collectAsStateWithLifecycle(
        initialValue = SensorUiState.Waiting,
        minActiveState = Lifecycle.State.RESUMED
    )

    var lastSavedReading by remember { mutableStateOf<CompassReading?>(null) }
    LaunchedEffect(uiState) {
        val active = uiState as? SensorUiState.Active ?: return@LaunchedEffect
        lastSavedReading = active.data
    }

    val appScope = remember(context) { (context.applicationContext as WatchToolkitApp).appScope }
    DisposableEffect(Unit) {
        onDispose {
            val latest = lastSavedReading
            if (latest != null) {
                appScope.launch {
                    preferences.saveCompassSnapshot(latest.degrees, latest.cardinal)
                    TileService.getUpdater(context).requestUpdate(CompassTileService::class.java)
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.CompassAccent

    ScreenScaffold(scrollState = scrollState) { _ ->
        when (val state = uiState) {
            SensorUiState.NoSensor -> {
                ToolEmptyOrErrorScreen(
                    title = "Compass",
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
                            text = "Reading compass",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }
                }
            }

            is SensorUiState.Active -> {
                val reading = state.data
                CompassActiveContent(
                    reading = reading,
                    accent = accent,
                    isAmbient = ambientState.isAmbient,
                    permissionDeniedNote = permissionDeniedNote,
                    scrollState = scrollState,
                    onToggleNorthMode = {
                        haptic.performHapticFeedback(HapticFeedbackType.ToggleOn)
                        if (settings.trueNorthEnabled && hasLocationPermission) {
                            permissionDeniedNote = false
                            scope.launch { preferences.setTrueNorthEnabled(false) }
                        } else if (hasLocationPermission) {
                            permissionDeniedNote = false
                            scope.launch { preferences.setTrueNorthEnabled(true) }
                        } else {
                            permissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.ACCESS_FINE_LOCATION
                                )
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun CompassActiveContent(
    reading: CompassReading,
    accent: Color,
    isAmbient: Boolean,
    permissionDeniedNote: Boolean,
    scrollState: androidx.compose.foundation.ScrollState,
    onToggleNorthMode: () -> Unit
) {
    // Track shortest continuous rotation angle so the needle never spins backward across 359 to 0.
    var continuousTargetDeg by remember { mutableFloatStateOf(-reading.degrees) }
    LaunchedEffect(reading.degrees) {
        val desiredMod = CompassMath.normalizeDegrees(-reading.degrees)
        val currentMod = CompassMath.normalizeDegrees(continuousTargetDeg)
        var delta = desiredMod - currentMod
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        continuousTargetDeg += delta
    }

    val dialRotation = if (isAmbient) {
        -reading.degrees
    } else {
        animateFloatAsState(
            targetValue = continuousTargetDeg,
            animationSpec = tween(durationMillis = 120),
            label = "compassRotation"
        ).value
    }

    val roundedDeg = reading.degrees.roundToInt() % 360
    val northLabel = when {
        reading.isTrueNorth -> "True North"
        reading.locationUnavailableForTrueNorth -> "Magnetic (no fix)"
        permissionDeniedNote -> "Magnetic (no location)"
        else -> "Magnetic"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ToolkitPalette.OledBlack)
            .semantics {
                contentDescription = "Compass heading $roundedDeg degrees ${reading.cardinal}, $northLabel"
            }
    ) {
        // Precision dial around the watch perimeter.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = (size.minDimension / 2f) - 10.dp.toPx()
            val center = Offset(size.width / 2f, size.height / 2f)

            // Fixed lubber mark at 12 o'clock.
            drawLine(
                color = accent,
                start = Offset(center.x, center.y - radius - 4.dp.toPx()),
                end = Offset(center.x, center.y - radius + 8.dp.toPx()),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round
            )

            rotate(degrees = dialRotation, pivot = center) {
                for (deg in 0 until 360 step 15) {
                    val isMajor = deg % 90 == 0
                    val isMid = deg % 45 == 0
                    val tickLen = when {
                        isMajor -> 10.dp.toPx()
                        isMid -> 7.dp.toPx()
                        else -> 4.dp.toPx()
                    }
                    val tickColor = when {
                        deg == 0 -> accent
                        isMajor -> Color.White
                        else -> if (isAmbient) Color(0xFF777777) else ToolkitPalette.Outline
                    }
                    val rad = Math.toRadians((deg - 90).toDouble())
                    val cosA = cos(rad).toFloat()
                    val sinA = sin(rad).toFloat()
                    drawLine(
                        color = tickColor,
                        start = Offset(
                            center.x + (radius - tickLen) * cosA,
                            center.y + (radius - tickLen) * sinA
                        ),
                        end = Offset(
                            center.x + radius * cosA,
                            center.y + radius * sinA
                        ),
                        strokeWidth = if (isMajor) 2.4.dp.toPx() else 1.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                // North triangle pointer inside bezel.
                val northTipY = center.y - radius + 12.dp.toPx()
                val needlePath = Path().apply {
                    moveTo(center.x, northTipY)
                    lineTo(center.x - 5.dp.toPx(), northTipY + 9.dp.toPx())
                    lineTo(center.x + 5.dp.toPx(), northTipY + 9.dp.toPx())
                    close()
                }
                drawPath(path = needlePath, color = accent)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding() + 8.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = reading.cardinal,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "$roundedDeg°",
                style = MaterialTheme.typography.displayMedium.tabular(),
                color = ToolkitPalette.TextPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (reading.source == CompassSource.ACCEL_MAG_FALLBACK) {
                    "$northLabel (Accel+Mag)"
                } else {
                    northLabel
                },
                style = MaterialTheme.typography.labelSmall,
                color = ToolkitPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (reading.needsCalibration) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Move in figure-8 to calibrate",
                    style = MaterialTheme.typography.bodyExtraSmall,
                    color = if (isAmbient) Color.White else ToolkitPalette.Warning,
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }

            if (!isAmbient) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onToggleNorthMode,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.SurfaceHigh,
                        contentColor = ToolkitPalette.TextPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = if (reading.isTrueNorth) "Switch to Magnetic" else "Use True North",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
