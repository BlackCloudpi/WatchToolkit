package com.watchtoolkit.app.tools.dice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.math.FairRandom
import com.watchtoolkit.app.tiles.DiceTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import kotlinx.coroutines.launch

@Composable
fun DiceScreen(
    preferences: ToolkitPreferences,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current
    val rng = remember { FairRandom() }

    val storedValue by preferences.diceFlow.collectAsStateWithLifecycle(initialValue = null)
    var rollNonce by remember { mutableIntStateOf(0) }
    val scaleAnim = remember { Animatable(1f) }
    val rotateAnim = remember { Animatable(0f) }

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    fun triggerRoll() {
        val rolled = rng.rollD6()
        rollNonce++
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            preferences.setDiceValue(rolled)
            TileService.getUpdater(context).requestUpdate(DiceTileService::class.java)
        }
        if (!ambientState.isAmbient) {
            scope.launch {
                scaleAnim.snapTo(0.84f)
                rotateAnim.snapTo(-14f)
                scaleAnim.animateTo(1f, tween(180))
            }
            scope.launch {
                rotateAnim.animateTo(0f, tween(200))
            }
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.DiceAccent

    ScreenScaffold(scrollState = scrollState) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding(), vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val face = storedValue
            val cd = if (face != null) "Die shows $face" else "Die not rolled yet"

            DieFaceCanvas(
                value = face,
                accent = accent,
                isAmbient = ambientState.isAmbient,
                modifier = Modifier
                    .size(84.dp)
                    .graphicsLayer {
                        if (!ambientState.isAmbient) {
                            scaleX = scaleAnim.value
                            scaleY = scaleAnim.value
                            rotationZ = rotateAnim.value
                        }
                    }
                    .clickable(
                        enabled = !ambientState.isAmbient,
                        role = Role.Button,
                        onClickLabel = "Roll die"
                    ) { triggerRoll() }
                    .semantics { contentDescription = cd }
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = face?.let { "Rolled $it" } ?: "Tap Roll",
                style = MaterialTheme.typography.titleMedium,
                color = ToolkitPalette.TextPrimary
            )

            if (!ambientState.isAmbient) {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { triggerRoll() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Roll",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun DieFaceCanvas(
    value: Int?,
    accent: Color,
    isAmbient: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val corner = CornerRadius(18.dp.toPx(), 18.dp.toPx())
        if (!isAmbient) {
            drawRoundRect(
                color = ToolkitPalette.Surface,
                cornerRadius = corner
            )
        }
        drawRoundRect(
            color = accent,
            cornerRadius = corner,
            style = Stroke(width = 2.5.dp.toPx())
        )

        if (value == null) return@Canvas

        val w = size.width
        val h = size.height
        val left = w * 0.28f
        val midX = w * 0.50f
        val right = w * 0.72f
        val top = h * 0.28f
        val midY = h * 0.50f
        val bottom = h * 0.72f
        val pipRadius = w * 0.085f

        val pips = when (value) {
            1 -> listOf(Offset(midX, midY))
            2 -> listOf(Offset(left, top), Offset(right, bottom))
            3 -> listOf(Offset(left, top), Offset(midX, midY), Offset(right, bottom))
            4 -> listOf(Offset(left, top), Offset(right, top), Offset(left, bottom), Offset(right, bottom))
            5 -> listOf(
                Offset(left, top),
                Offset(right, top),
                Offset(midX, midY),
                Offset(left, bottom),
                Offset(right, bottom)
            )
            else -> listOf(
                Offset(left, top),
                Offset(right, top),
                Offset(left, midY),
                Offset(right, midY),
                Offset(left, bottom),
                Offset(right, bottom)
            )
        }

        val pipColor = if (isAmbient) Color.White else ToolkitPalette.TextPrimary
        for (pip in pips) {
            drawCircle(color = pipColor, radius = pipRadius, center = pip)
        }
    }
}
