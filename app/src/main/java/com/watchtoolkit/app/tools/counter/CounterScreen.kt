package com.watchtoolkit.app.tools.counter

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.data.ToolkitPreferences
import com.watchtoolkit.app.core.math.CounterMath
import com.watchtoolkit.app.tiles.CounterTileService
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.launch

@Composable
fun CounterScreen(
    preferences: ToolkitPreferences,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current

    val count by preferences.counterFlow.collectAsStateWithLifecycle(initialValue = 0)

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    fun mutateCounter(transform: (Int) -> Int) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            preferences.updateCounter(transform)
            TileService.getUpdater(context).requestUpdate(CounterTileService::class.java)
        }
    }

    val scrollState = rememberScrollState()
    val accent = if (ambientState.isAmbient) Color.White else ToolkitPalette.CounterAccent

    ScreenScaffold(scrollState = scrollState) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding(), vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Counter",
                style = MaterialTheme.typography.titleSmall,
                color = ToolkitPalette.TextSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.displayLarge.tabular(),
                color = ToolkitPalette.TextPrimary,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics {
                    contentDescription = "Count $count"
                }
            )

            if (!ambientState.isAmbient) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(0.86f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledIconButton(
                        onClick = { mutateCounter(CounterMath::decrement) },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = ToolkitPalette.SurfaceHigh,
                            contentColor = ToolkitPalette.TextPrimary
                        ),
                        modifier = Modifier
                            .size(54.dp)
                            .semantics { contentDescription = "Decrement counter" }
                    ) {
                        Text(
                            text = "-",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    FilledIconButton(
                        onClick = { mutateCounter(CounterMath::increment) },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = accent,
                            contentColor = ToolkitPalette.OledBlack
                        ),
                        modifier = Modifier
                            .size(54.dp)
                            .semantics { contentDescription = "Increment counter" }
                    ) {
                        Text(
                            text = "+",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            preferences.setCounter(CounterMath.reset())
                            TileService.getUpdater(context).requestUpdate(CounterTileService::class.java)
                        }
                    },
                    enabled = count != 0,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 88.dp, minHeight = 48.dp)
                ) {
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}
