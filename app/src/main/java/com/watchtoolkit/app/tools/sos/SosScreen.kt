package com.watchtoolkit.app.tools.sos

import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.findActivity
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

// SOS Morse cadence in 180 ms unit steps: pair of (flashOn, durationUnits).
private val SOS_PATTERN = listOf(
    true to 1, false to 1, true to 1, false to 1, true to 1, false to 3,   // S (...)
    true to 3, false to 1, true to 3, false to 1, true to 3, false to 3,   // O (---)
    true to 1, false to 1, true to 1, false to 1, true to 1, false to 7    // S (...) + word gap
)

private const val MORSE_UNIT_MS = 180L

@Composable
fun SosScreen(
    onStop: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val ambientState = LocalAmbientState.current

    var isRunning by remember { mutableStateOf(true) }
    var flashOn by remember { mutableStateOf(false) }

    KeepScreenOnEffect(enabled = isRunning && !ambientState.isAmbient)

    // Raise window brightness to maximum while SOS flash is active and restore on exit.
    DisposableEffect(context, isRunning, ambientState.isAmbient) {
        val window = context.findActivity()?.window
        val previousBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

        if (window != null && isRunning && !ambientState.isAmbient) {
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
            window.attributes = lp
        }

        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = previousBrightness
                window.attributes = lp
            }
        }
    }

    LaunchedEffect(isRunning, ambientState.isAmbient) {
        if (!isRunning || ambientState.isAmbient) {
            flashOn = false
            return@LaunchedEffect
        }
        var step = 0
        while (isActive) {
            val (lit, units) = SOS_PATTERN[step]
            flashOn = lit
            delay(units * MORSE_UNIT_MS)
            step = (step + 1) % SOS_PATTERN.size
        }
    }

    val bgColor = if (flashOn && isRunning && !ambientState.isAmbient) Color.White else Color.Black
    val fgColor = if (bgColor == Color.White) Color.Black else Color.White

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .padding(horizontal = roundSafeHorizontalPadding(), vertical = 24.dp)
            .semantics {
                contentDescription = "SOS Morse beacon"
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "SOS",
                style = MaterialTheme.typography.displaySmall,
                color = fgColor,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = when {
                    ambientState.isAmbient -> "Paused in ambient"
                    isRunning -> "... --- ..."
                    else -> "Stopped"
                },
                style = MaterialTheme.typography.bodySmall,
                color = fgColor,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    isRunning = false
                    flashOn = false
                    onStop()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = fgColor,
                    contentColor = bgColor
                ),
                border = BorderStroke(2.dp, fgColor),
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .defaultMinSize(minHeight = 52.dp)
            ) {
                Text(
                    text = "Stop",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
