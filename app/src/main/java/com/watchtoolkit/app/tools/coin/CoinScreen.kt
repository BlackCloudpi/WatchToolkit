package com.watchtoolkit.app.tools.coin

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.watchtoolkit.app.core.math.CoinSide
import com.watchtoolkit.app.core.math.FairRandom
import com.watchtoolkit.app.tiles.CoinTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import kotlinx.coroutines.launch

@Composable
fun CoinScreen(
    preferences: ToolkitPreferences,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current
    val rng = remember { FairRandom() }

    val coinSide by preferences.coinFlow.collectAsStateWithLifecycle(initialValue = null)
    val flipRotation = remember { Animatable(0f) }

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    fun triggerFlip() {
        val side = rng.flipCoin()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            preferences.setCoinSide(side)
            TileService.getUpdater(context).requestUpdate(CoinTileService::class.java)
        }
        if (!ambientState.isAmbient) {
            scope.launch {
                flipRotation.snapTo(0f)
                flipRotation.animateTo(180f, tween(220))
                flipRotation.snapTo(0f)
            }
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.CoinAccent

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
            val side = coinSide
            val cd = side?.let { "Coin landed on ${it.label}" } ?: "Coin not flipped yet"

            Box(
                modifier = Modifier
                    .size(84.dp)
                    .graphicsLayer {
                        if (!ambientState.isAmbient) {
                            rotationX = flipRotation.value
                            cameraDistance = 12f * density
                        }
                    }
                    .clickable(
                        enabled = !ambientState.isAmbient,
                        role = Role.Button,
                        onClickLabel = "Flip coin"
                    ) { triggerFlip() }
                    .semantics { contentDescription = cd },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val outerRadius = size.minDimension / 2f
                    if (!ambientState.isAmbient) {
                        drawCircle(
                            color = ToolkitPalette.Surface,
                            radius = outerRadius
                        )
                    }
                    drawCircle(
                        color = accent,
                        radius = outerRadius - 2.dp.toPx(),
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = if (ambientState.isAmbient) Color.White else accent.copy(alpha = 0.45f),
                        radius = outerRadius - 10.dp.toPx(),
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }

                Text(
                    text = when (side) {
                        CoinSide.HEADS -> "H"
                        CoinSide.TAILS -> "T"
                        null -> "?"
                    },
                    style = MaterialTheme.typography.displayMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = side?.label ?: "Tap Flip",
                style = MaterialTheme.typography.titleMedium,
                color = ToolkitPalette.TextPrimary
            )

            if (!ambientState.isAmbient) {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { triggerFlip() },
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
                        text = "Flip",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
